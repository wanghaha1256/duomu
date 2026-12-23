package duomu

import (
	"context"
	"database/sql"
	"database/sql/driver"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"modernc.org/sqlite"
)

type lifecycleQueryGate struct {
	dsn     string
	started chan struct{}
	release chan struct{}
	once    sync.Once
}

func (gate *lifecycleQueryGate) Driver() driver.Driver { return &sqlite.Driver{} }

func (gate *lifecycleQueryGate) Connect(context.Context) (driver.Conn, error) {
	conn, err := gate.Driver().Open(gate.dsn)
	if err != nil {
		return nil, err
	}
	return &lifecycleQueryConn{Conn: conn, gate: gate}, nil
}

type lifecycleQueryConn struct {
	driver.Conn
	gate *lifecycleQueryGate
}

func (conn *lifecycleQueryConn) QueryContext(ctx context.Context, query string, args []driver.NamedValue) (driver.Rows, error) {
	rows, err := conn.Conn.(driver.QueryerContext).QueryContext(ctx, query, args)
	if err != nil || !strings.Contains(query, "FROM session_lifecycle WHERE machine = ''") {
		return rows, err
	}
	return &lifecycleQueryRows{Rows: rows, gate: conn.gate, ctx: ctx}, nil
}

type lifecycleQueryRows struct {
	driver.Rows
	gate *lifecycleQueryGate
	ctx  context.Context
}

func (rows *lifecycleQueryRows) Next(values []driver.Value) error {
	rows.gate.once.Do(func() {
		close(rows.gate.started)
		select {
		case <-rows.gate.release:
		case <-rows.ctx.Done():
		}
	})
	return rows.Rows.Next(values)
}

func TestSessionLifecycleScanDoesNotBlockMessageSend(t *testing.T) {
	sp := newRouterTestSuper(t, newFakeHerdr(t))
	sp.s.herdr = nil
	if _, err := sp.db.Exec(`INSERT INTO session_lifecycle(key, id, machine, kind, session, name)
		VALUES('local-history', 'history-1', '', 'claude', 'ordinary-session', 'ordinary-worker')`); err != nil {
		t.Fatal(err)
	}
	if err := sp.db.Close(); err != nil {
		t.Fatal(err)
	}
	gate := &lifecycleQueryGate{
		dsn:     "file:" + filepath.Join(sp.dir, "herd.db"),
		started: make(chan struct{}),
		release: make(chan struct{}),
	}
	sp.db = sql.OpenDB(gate)
	sp.db.SetMaxOpenConns(1)
	defer sp.db.Close()
	ctx, cancel := context.WithCancel(context.Background())
	scanned := make(chan struct{})
	go func() {
		defer close(scanned)
		sp.s.collectLocalSessionCandidates(ctx)
	}()
	recorder := httptest.NewRecorder()
	sent := make(chan struct{})
	defer func() {
		cancel()
		close(gate.release)
		<-scanned
		<-sent
	}()
	select {
	case <-gate.started:
	case <-time.After(3 * time.Second):
		close(sent)
		t.Fatal("lifecycle scan did not start")
	}
	waitCount := sp.db.Stats().WaitCount
	go func() {
		defer close(sent)
		request := httptest.NewRequest(http.MethodPost, "/api/super/say",
			strings.NewReader(`{"text":"continue","client_id":"lifecycle-concurrent-send"}`))
		sp.s.superSay(recorder, request)
	}()
	deadline := time.Now().Add(3 * time.Second)
	for sp.db.Stats().WaitCount == waitCount && time.Now().Before(deadline) {
		time.Sleep(time.Millisecond)
	}
	if sp.db.Stats().WaitCount == waitCount {
		t.Fatal("message send did not reach the occupied database connection")
	}
	gate.release <- struct{}{}
	select {
	case <-sent:
	case <-time.After(3 * time.Second):
		t.Fatal("lifecycle scan and message send deadlocked")
	}
	select {
	case <-scanned:
	case <-time.After(3 * time.Second):
		t.Fatal("lifecycle scan did not finish after message send")
	}
	if recorder.Code != http.StatusOK {
		t.Fatalf("send: %d %s", recorder.Code, recorder.Body.String())
	}
	replay := httptest.NewRecorder()
	sp.s.superSay(replay, httptest.NewRequest(http.MethodPost, "/api/super/say",
		strings.NewReader(`{"text":"continue","client_id":"lifecycle-concurrent-send"}`)))
	if replay.Code != http.StatusOK || replay.Body.String() != recorder.Body.String() {
		t.Fatalf("message replay changed: %d %s", replay.Code, replay.Body.String())
	}
	var entries, triggers int
	if err := sp.db.QueryRow(`SELECT (SELECT count(*) FROM entries), (SELECT count(*) FROM triggers)`).
		Scan(&entries, &triggers); err != nil || entries != 1 || triggers != 1 {
		t.Fatalf("entries=%d triggers=%d error=%v", entries, triggers, err)
	}
}
