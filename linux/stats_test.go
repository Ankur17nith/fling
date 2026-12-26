package main

import (
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
	"time"
)

// fakeSites answers like the real sites do, for the user "ankur" only.
func fakeSites(t *testing.T) (down *bool) {
	down = new(bool)
	today := time.Now().UTC().Unix() / secondsPerDay * secondsPerDay
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		known := strings.Contains(string(body)+r.URL.RawQuery, "ankur")
		switch {
		case *down:
			w.WriteHeader(http.StatusBadGateway)
		case r.URL.Path == "/graphql" && !known:
			fmt.Fprint(w, `{"errors":[{"message":"That user does not exist."}],"data":{"matchedUser":null}}`)
		case r.URL.Path == "/graphql":
			fmt.Fprintf(w, `{"data":{"matchedUser":{"submitStatsGlobal":{"acSubmissionNum":[{"difficulty":"All","count":253},
				{"difficulty":"Easy","count":60},{"difficulty":"Medium","count":141},{"difficulty":"Hard","count":52}]},
				"thisYear":{"submissionCalendar":"{\"%d\": 3}"},"lastYear":{"submissionCalendar":"{\"%d\": 1, \"%d\": 1}"}},
				"userContestRanking":{"rating":1840.6}}}`, today, today-secondsPerDay, today-3*secondsPerDay)
		case !known:
			w.WriteHeader(http.StatusBadRequest)
			fmt.Fprint(w, `{"status":"FAILED","comment":"handles: User with handle x not found"}`)
		case r.URL.Path == "/api/user.info":
			fmt.Fprint(w, `{"status":"OK","result":[{"handle":"ankur","rating":1423,"maxRating":1480,"rank":"specialist"}]}`)
		default:
			fmt.Fprint(w, `{"status":"OK","result":[
				{"problem":{"contestId":4,"index":"A"},"verdict":"OK"},{"problem":{"contestId":4,"index":"A"},"verdict":"OK"},
				{"problem":{"contestId":4,"index":"B"},"verdict":"WRONG_ANSWER"},{"problem":{"contestId":71,"index":"A"},"verdict":"OK"}]}`)
		}
	}))
	oldLeetCode, oldCodeforces := leetcodeURL, codeforcesURL
	leetcodeURL, codeforcesURL = srv.URL+"/graphql", srv.URL+"/api/"
	t.Cleanup(func() { srv.Close(); leetcodeURL, codeforcesURL = oldLeetCode, oldCodeforces })
	return down
}

func TestStatsCards(t *testing.T) {
	down := fakeSites(t)
	path := filepath.Join(t.TempDir(), "fling", "stats.json")
	b := newStatsBoard(path)
	changes := 0
	b.changed = func() { changes++ }
	now := time.Now()
	b.refresh(now)
	if len(b.all()) != 0 {
		t.Fatalf("cards without usernames: %v", b.all())
	}

	// A new username is loaded at once, however fresh the last refresh is.
	if err := saveJSON(path, map[string]string{"leetcode": "ankur", "codeforces": "ankur"}); err != nil {
		t.Fatal(err)
	}
	b.refresh(now)
	want := []statsCard{
		{"LeetCode", "253 solved", []string{"2-day streak", "60 easy", "141 medium", "52 hard", "1841 contest rating"}, "https://leetcode.com/u/ankur/"},
		{"Codeforces", "1423 rating", []string{"Specialist", "2 solved", "1480 best rating"}, "https://codeforces.com/profile/ankur"},
	}
	if got := b.all(); !reflect.DeepEqual(got, want) {
		t.Fatalf("got %v\nwant %v", got, want)
	}

	*down = true
	seen := changes
	b.refresh(now.Add(time.Minute))
	if changes != seen {
		t.Error("refreshed again although the stats were fresh")
	}
	b.refresh(now.Add(time.Hour))
	got := b.all()[0]
	if got.Headline != "253 solved" || !strings.HasPrefix(got.Lines[len(got.Lines)-1], "As of ") || !b.failed {
		t.Errorf("offline: %v", got)
	}
}

func TestStatsUnknownUser(t *testing.T) {
	fakeSites(t)
	for _, site := range statsSites {
		if _, err := site.card("nobody"); err != errNoUser {
			t.Errorf("%s: %v", site.name, err)
		}
	}
}

func TestStreak(t *testing.T) {
	for _, c := range []struct {
		days []int64
		want string
	}{
		{nil, "No streak"},
		{[]int64{100, 99, 98, 96}, "3-day streak"},
		{[]int64{99, 98}, "2-day streak at risk"},
		{[]int64{98, 97}, "No streak"},
	} {
		days := map[int64]bool{}
		for _, d := range c.days {
			days[d] = true
		}
		if got := streakText(days, 100); got != c.want {
			t.Errorf("%v: got %q, want %q", c.days, got, c.want)
		}
	}
}
