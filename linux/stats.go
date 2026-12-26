package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"
)

// Variables, so that tests can use a local server instead.
var (
	leetcodeURL   = "https://leetcode.com/graphql"
	codeforcesURL = "https://codeforces.com/api/"
)

var (
	statsHTTP = &http.Client{Timeout: 30 * time.Second}
	errNoUser = errors.New("no such user")
)

const (
	maxStatsReply = 64 << 20
	// Codeforces allows one request every two seconds.
	codeforcesPause = 2 * time.Second
)

// statsCard is what the notch shows for one site. The texts are ready to
// display, so every notch shows the same thing. A notch may set apart texts
// that start with a number, like "60 easy".
type statsCard struct {
	Site     string
	Headline string
	Lines    []string
	URL      string
}

type statsSite struct {
	key, name, profile string
	fetch              func(user string) (statsCard, error)
}

var statsSites = []statsSite{
	{"leetcode", "LeetCode", "https://leetcode.com/u/%s/", fetchLeetCode},
	{"codeforces", "Codeforces", "https://codeforces.com/profile/%s", fetchCodeforces},
}

func (s statsSite) card(user string) (statsCard, error) {
	card, err := s.fetch(user)
	card.Site = s.name
	card.URL = fmt.Sprintf(s.profile, url.PathEscape(user))
	return card, err
}

const leetcodeQuery = `query($user: String!, $lastYear: Int!) {
  matchedUser(username: $user) {
    submitStatsGlobal { acSubmissionNum { difficulty count } }
    thisYear: userCalendar { submissionCalendar }
    lastYear: userCalendar(year: $lastYear) { submissionCalendar }
  }
  userContestRanking(username: $user) { rating }
}`

func fetchLeetCode(user string) (statsCard, error) {
	now := time.Now().UTC()
	body, err := json.Marshal(map[string]any{
		"query":     leetcodeQuery,
		"variables": map[string]any{"user": user, "lastYear": now.Year() - 1},
	})
	if err != nil {
		return statsCard{}, err
	}
	res, err := statsHTTP.Post(leetcodeURL, "application/json", bytes.NewReader(body))
	if err != nil {
		return statsCard{}, err
	}
	defer res.Body.Close()
	type calendar struct{ SubmissionCalendar string }
	var reply struct {
		Data *struct {
			MatchedUser *struct {
				SubmitStatsGlobal struct {
					AcSubmissionNum []struct {
						Difficulty string
						Count      int
					}
				}
				ThisYear, LastYear calendar
			}
			UserContestRanking *struct{ Rating float64 }
		}
	}
	if err := readStats(res, &reply); err != nil {
		return statsCard{}, err
	}
	if reply.Data == nil {
		return statsCard{}, errors.New("LeetCode sent an unexpected answer")
	}
	u := reply.Data.MatchedUser
	if u == nil {
		return statsCard{}, errNoUser
	}
	solved := map[string]int{}
	for _, n := range u.SubmitStatsGlobal.AcSubmissionNum {
		solved[n.Difficulty] = n.Count
	}
	// Both calendars map the start of a UTC day, in seconds, to submissions.
	days := map[int64]bool{}
	for _, c := range []calendar{u.LastYear, u.ThisYear} {
		var counts map[int64]int
		if c.SubmissionCalendar == "" {
			continue
		}
		if err := json.Unmarshal([]byte(c.SubmissionCalendar), &counts); err != nil {
			return statsCard{}, fmt.Errorf("LeetCode calendar: %w", err)
		}
		for second, count := range counts {
			if count > 0 {
				days[second/secondsPerDay] = true
			}
		}
	}
	card := statsCard{
		Headline: fmt.Sprintf("%d solved", solved["All"]),
		Lines: []string{
			streakText(days, now.Unix()/secondsPerDay),
			fmt.Sprintf("%d easy", solved["Easy"]),
			fmt.Sprintf("%d medium", solved["Medium"]),
			fmt.Sprintf("%d hard", solved["Hard"]),
		},
	}
	if c := reply.Data.UserContestRanking; c != nil && c.Rating > 0 {
		card.Lines = append(card.Lines, fmt.Sprintf("%.0f contest rating", c.Rating))
	}
	return card, nil
}

const secondsPerDay = 24 * 60 * 60

// streakText counts the days in a row up to today. LeetCode's own streak field
// is the longest one instead. LeetCode days start at midnight UTC.
func streakText(days map[int64]bool, today int64) string {
	last := today
	if !days[today] {
		last--
	}
	streak := 0
	for days[last-int64(streak)] {
		streak++
	}
	switch {
	case streak == 0:
		return "No streak"
	case !days[today]:
		return fmt.Sprintf("%d-day streak at risk", streak)
	}
	return fmt.Sprintf("%d-day streak", streak)
}

func fetchCodeforces(user string) (statsCard, error) {
	var info []struct {
		Rating, MaxRating int
		Rank              string
	}
	if err := askCodeforces("user.info", url.Values{"handles": {user}}, &info); err != nil {
		return statsCard{}, err
	}
	if len(info) != 1 {
		return statsCard{}, errNoUser
	}
	time.Sleep(codeforcesPause)
	type problem struct {
		ContestID      int
		ProblemsetName string
		Index          string
	}
	var submissions []struct {
		Problem problem
		Verdict string
	}
	if err := askCodeforces("user.status", url.Values{"handle": {user}}, &submissions); err != nil {
		return statsCard{}, err
	}
	solved := map[problem]bool{}
	for _, s := range submissions {
		if s.Verdict == "OK" {
			solved[s.Problem] = true
		}
	}
	u := info[0]
	total := fmt.Sprintf("%d solved", len(solved))
	if u.Rank == "" {
		return statsCard{Headline: "Unrated", Lines: []string{total}}, nil
	}
	return statsCard{
		Headline: fmt.Sprintf("%d rating", u.Rating),
		Lines: []string{
			strings.ToUpper(u.Rank[:1]) + u.Rank[1:],
			total,
			fmt.Sprintf("%d best rating", u.MaxRating),
		},
	}, nil
}

func askCodeforces(method string, args url.Values, result any) error {
	res, err := statsHTTP.Get(codeforcesURL + method + "?" + args.Encode())
	if err != nil {
		return err
	}
	defer res.Body.Close()
	reply := struct {
		Status, Comment string
		Result          any
	}{Result: result}
	// A refusal comes with status 400 and the reason in the same format.
	if res.StatusCode == http.StatusBadRequest {
		res.StatusCode = http.StatusOK
	}
	if err := readStats(res, &reply); err != nil {
		return err
	}
	if reply.Status != "OK" {
		if strings.Contains(reply.Comment, "not found") {
			return errNoUser
		}
		return fmt.Errorf("Codeforces: %s", reply.Comment)
	}
	return nil
}

func readStats(res *http.Response, into any) error {
	if res.StatusCode != http.StatusOK {
		return fmt.Errorf("%s answered %s", res.Request.URL.Host, res.Status)
	}
	return json.NewDecoder(io.LimitReader(res.Body, maxStatsReply)).Decode(into)
}
