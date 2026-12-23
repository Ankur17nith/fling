package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func testTodos(t *testing.T) *todoStore {
	s, err := openTodos(filepath.Join(t.TempDir(), "todos.json"))
	if err != nil {
		t.Fatal(err)
	}
	return s
}

func TestTodosSurviveRestart(t *testing.T) {
	s := testTodos(t)
	added, err := s.add("  DBMS   assignment ")
	if err != nil {
		t.Fatal(err)
	}
	again, err := openTodos(s.path)
	if err != nil {
		t.Fatal(err)
	}
	if got := again.all(); len(got) != 1 || got[0] != added || got[0].Text != "DBMS assignment" {
		t.Fatal(got)
	}
	if _, err := s.add(" \n"); err == nil {
		t.Fatal("empty to-do was accepted")
	}
}

func TestNewestChangeWins(t *testing.T) {
	s := testTodos(t)
	item, _ := s.add("read")
	old, ahead := item, item
	old.Updated--
	old.Done = true
	s.apply([]Todo{old})
	if s.all()[0].Done {
		t.Fatal("an older change won")
	}
	// The phone's clock is an hour fast, and the laptop still gets its turn.
	ahead.Updated += time.Hour.Milliseconds()
	ahead.Done = true
	s.apply([]Todo{ahead})
	if !s.all()[0].Done {
		t.Fatal("a newer change lost")
	}
	s.setDone(item.ID, false)
	if s.all()[0].Done || !s.all()[0].newerThan(ahead) {
		t.Fatal("the laptop could not undo it")
	}
}

func TestDeletedStaysDeleted(t *testing.T) {
	s := testTodos(t)
	item, _ := s.add("secret plan")
	s.add("other")
	if err := s.remove(item.ID); err != nil {
		t.Fatal(err)
	}
	// The phone had not heard of it, and changed the to-do later.
	late := item
	late.Done, late.Updated = true, item.Updated+time.Hour.Milliseconds()
	s.apply([]Todo{late})
	if got := s.today(); len(got) != 1 || got[0].Text != "other" {
		t.Fatal(got)
	}
	if s.remove(item.ID) == nil || s.setDone(item.ID, false) == nil {
		t.Fatal("a deleted to-do could be changed")
	}
	// The phone still hears about it, but the text is gone.
	saved, _ := os.ReadFile(s.path)
	if got := s.all(); len(got) != 2 || !got[0].Deleted || !got[0].valid() || bytes.Contains(saved, []byte("secret")) {
		t.Fatal(got)
	}
	// Forgotten in the end.
	s.now = func() time.Time { return time.UnixMilli(late.Updated).Add(2 * keepDoneFor) }
	s.add("new")
	if got := s.all(); len(got) != 2 {
		t.Fatal(got)
	}
}

func TestTodayHidesOldDoneItems(t *testing.T) {
	s := testTodos(t)
	clock := time.Date(2026, 1, 5, 20, 0, 0, 0, time.Local)
	s.now = func() time.Time { return clock }
	first, _ := s.add("first")
	s.add("second")
	s.setDone(first.ID, true)
	if got := s.today(); len(got) != 2 || got[1].Text != "first" {
		t.Fatal(got)
	}
	clock = clock.Add(12 * time.Hour)
	if got := s.today(); len(got) != 1 || got[0].Text != "second" {
		t.Fatal(got)
	}
	clock = clock.Add(2 * keepDoneFor)
	s.add("third")
	if got := s.all(); len(got) != 2 {
		t.Fatal("old done item was kept", got)
	}
}

func TestSyncEndpoint(t *testing.T) {
	s, ts := testServer(t)
	s.todos = testTodos(t)
	s.todos.add("from laptop")
	sync := func(token string, todos []Todo) (int, []Todo) {
		body, _ := json.Marshal(todoList{todos})
		req, _ := http.NewRequest("POST", ts.URL+"/v1/todos", bytes.NewReader(body))
		req.Header.Set("Authorization", "Bearer "+token)
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		var out todoList
		json.NewDecoder(res.Body).Decode(&out)
		return res.StatusCode, out.Todos
	}
	phone := []Todo{
		{ID: "0123456789abcdef", Text: "from phone", Created: 1, Updated: 1},
		{ID: "../../bad", Text: "bad id", Created: 1, Updated: 1},
	}
	if code, got := sync("secret", phone); code != 200 || len(got) != 2 || got[0].Text != "from phone" {
		t.Fatal(code, got)
	}
	if code, _ := sync("wrong", phone); code != 401 {
		t.Fatal(code)
	}
}
