package duomu

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/TaoSama/duomu/internal/extproto"
)

func ownerBotTopicQuestion(t *testing.T, fixture *botTestFixture, id, quoted, text string) (*Trigger, string) {
	t.Helper()
	message := extproto.Message{ChatID: botDM, ChatKind: "dm", ID: id, Sender: botOwner, Text: text}
	if quoted != "" {
		message.ReplyQuote = &extproto.LarkReplyQuote{MessageID: quoted}
	}
	botReceive(t, fixture.bot, message)
	anchor, err := mainLarkIncomingAnchor(fixture.sp.db, convID(larkBotID, botDM), id)
	must(t, err)
	fixture.sp.mu.Lock()
	defer fixture.sp.mu.Unlock()
	for _, trigger := range fixture.sp.st.Triggers {
		if trigger.Source == larkBotSource && trigger.Ref == id && anchor != "" {
			return trigger, anchor
		}
	}
	t.Fatalf("no owner trigger and projection for %s", id)
	return nil, ""
}

func ownerBotTopicReply(t *testing.T, fixture *botTestFixture, trigger *Trigger, topic, extra string, status int) *OutboxItem {
	t.Helper()
	response := httptest.NewRecorder()
	fixture.sp.s.superReply(response, httptest.NewRequest(http.MethodPost, "/api/super/reply", strings.NewReader(fmt.Sprintf(
		`{"thread":%q,"re":%q,"text":"Bot answer","topic":%q%s}`, trigger.Thread, trigger.ID, topic, extra))))
	if response.Code != status {
		t.Fatalf("reply = %d %s", response.Code, response.Body)
	}
	var result struct{ Sent string }
	must(t, json.Unmarshal(response.Body.Bytes(), &result))
	out := fixture.h.store.out(result.Sent)
	if out == nil {
		t.Fatalf("missing outbox: %s", response.Body)
	}
	return out
}

func mainChatTopicPage(t *testing.T, sp *Super, name, before string) ([]*Entry, string) {
	t.Helper()
	response := httptest.NewRecorder()
	sp.s.superTopic(response, httptest.NewRequest(http.MethodGet, "/api/super/topic?name="+url.QueryEscape(name)+"&before="+before, nil))
	var page struct {
		Entries []*Entry
		Before  string
	}
	if response.Code != http.StatusOK {
		t.Fatalf("topic detail = %d %s", response.Code, response.Body)
	}
	must(t, json.Unmarshal(response.Body.Bytes(), &page))
	return page.Entries, page.Before
}

func TestOwnerBotTopicDispatchAndReferencedReplies(t *testing.T) {
	for _, mode := range []string{"spawn", "resume"} {
		t.Run(mode, func(t *testing.T) {
			fixture := newBotTestFixture(t)
			sp := fixture.sp
			sp.st.Settings.Paused = true
			question, anchor := ownerBotTopicQuestion(t, fixture, "review-question", "", "Review this change")
			_, unrelated := ownerBotTopicQuestion(t, fixture, "other-question", "", "Separate question")
			const name, topic = "review-worker", "Code review"
			cwd := t.TempDir()
			if mode == "resume" {
				sp.st.Workers["stopped-worker"] = &Worker{Name: "stopped-worker", Kind: "claude",
					Cwd: cwd, Thread: question.Thread, Session: "review-session", Ended: true}
			}
			body := spawnBody{Name: name, Kind: "claude", Cwd: cwd, Task: "Review", Re: &question.ID, Topic: topic, Alias: new(string)}
			if mode == "resume" {
				body.Resume = "stopped-worker"
			}
			request, err := json.Marshal(body)
			must(t, err)
			response := httptest.NewRecorder()
			sp.s.superSpawn(response, httptest.NewRequest(http.MethodPost, "/api/super/spawn", strings.NewReader(string(request))))
			if response.Code != http.StatusAccepted {
				t.Fatalf("dispatch = %d %s", response.Code, response.Body)
			}
			sp.mu.Lock()
			worker := cloneWorker(sp.st.Workers[name])
			sp.mu.Unlock()
			if worker.Topic != topic || worker.LarkRequestTrigger != question.ID {
				t.Fatalf("wrong worker topic or request: %+v", worker)
			}
			if got := loadMainLarkChatEntry(sp.db, anchor); got == nil || got.Topic != topic {
				t.Fatalf("dispatch did not file the original question: %+v", got)
			}
			if got := loadMainLarkChatEntry(sp.db, unrelated); got == nil || got.Topic != "" {
				t.Fatalf("dispatch claimed an unrelated question: %+v", got)
			}
			must(t, sp.Report(t.Context(), name, "Review completed"))
			var reportID string
			sp.mu.Lock()
			for _, trigger := range sp.st.Triggers {
				if trigger.Source == "worker" && trigger.LarkRequestTrigger == question.ID {
					reportID = trigger.ID
				}
			}
			sp.mu.Unlock()
			if reportID == "" {
				t.Fatal("worker report did not retain the original Feishu request")
			}
			for _, reference := range []*Trigger{question, {ID: reportID, Thread: question.Thread}} {
				for _, flags := range []string{"", `,"progress":true`} {
					out := ownerBotTopicReply(t, fixture, reference, "", flags, http.StatusOK)
					if out.State != extproto.DeliverySent || out.MainChatTopic != topic || out.MainChatAnchor != anchor || out.ReplyTo != question.Ref {
						t.Fatalf("reference %s (%s) did not inherit the topic: %+v", reference.ID, flags, out)
					}
				}
			}
			rows, _ := mainChatTopicPage(t, sp, topic, "")
			projectedReplies := 0
			for _, entry := range rows {
				if entry.Channel == larkBotID && entry.Role == "collie" {
					projectedReplies++
					if entry.Topic != topic || entry.Re == nil || entry.Re.Entry != anchor {
						t.Fatalf("wrong projected reply: %+v", entry)
					}
				}
			}
			if projectedReplies != 4 {
				t.Fatalf("projected replies = %d, want 4", projectedReplies)
			}
		})
	}
}

func TestOwnerBotTopicExactAnchorsAndManualReopen(t *testing.T) {
	fixture := newBotTestFixture(t)
	sp := fixture.sp
	sp.st.Settings.Paused = true
	const topic = "Review"
	first, firstID := ownerBotTopicQuestion(t, fixture, "first-ask", "", "First question")
	unrelated, unrelatedID := ownerBotTopicQuestion(t, fixture, "second-ask", "", "Separate question")
	out := ownerBotTopicReply(t, fixture, first, topic, "", http.StatusOK)
	if out.State != extproto.DeliverySent || out.MainChatTopic != topic || out.MainChatAnchor != firstID || out.ReplyTo != first.Ref {
		t.Fatalf("wrong outbox: %+v", out)
	}
	if entry := loadMainLarkChatEntry(sp.db, unrelatedID); entry.Topic != "" {
		t.Fatalf("adjacent question claimed: %+v", entry)
	}
	followUp, followUpID := ownerBotTopicQuestion(t, fixture, "quoted-ask", out.MessageID, "Follow-up")
	sp.mu.Lock()
	closed, err := sp.closeTopicLocked(topic)
	recent := sp.recentTopicsLocked(time.Now().Add(-time.Hour), 5)
	sp.mu.Unlock()
	must(t, err)
	if !closed || !slices.Equal(recent, []string{topic}) {
		t.Fatalf("Feishu-only topic missing from close/recent: %t %v", closed, recent)
	}
	hint := sp.deliveryPrompt(routerName, "duomu", []*Trigger{followUp}, larkDelivery{mode: larkOwner}, false, 0)
	if !strings.Contains(hint, "[topic: Review]") {
		t.Fatalf("trusted topic hint missing: %s", hint)
	}
	plainHint := sp.deliveryPrompt(routerName, "duomu", []*Trigger{unrelated}, larkDelivery{mode: larkOwner}, false, 0)
	if strings.Contains(plainHint, "[topic:") {
		t.Fatalf("unrelated question got topic hint: %s", plainHint)
	}
	for _, other := range []Trigger{
		{Source: larkSource, Thread: "ext:" + convID(larkxID, botDM), Ref: first.Ref, LarkRequest: first.LarkRequest},
		{Source: larkBotSource, Thread: "ext:" + convID(larkBotID, botGroup), Ref: first.Ref, LarkRequest: first.LarkRequest},
		{Source: larkBotSource, Thread: first.Thread, Ref: first.Ref, LarkRequest: &larkRequest{Actor: larkMember, Sender: "visitor"}},
	} {
		hint := sp.deliveryPrompt(routerName, "duomu", []*Trigger{&other}, larkDelivery{mode: larkOwner}, false, 0)
		if strings.Contains(hint, "[topic:") {
			t.Fatalf("untrusted source got topic hint: %s", hint)
		}
	}
	control := ownerBotTopicReply(t, fixture, unrelated, topic, `,"progress":true`, http.StatusOK)
	if control.MainChatAnchor != "" || control.MainChatTopic != "" {
		t.Fatalf("progress queued as a topic answer: %+v", control)
	}
	inherited := ownerBotTopicReply(t, fixture, followUp, "", "", http.StatusOK)
	if inherited.MainChatTopic != topic || inherited.MainChatAnchor != followUpID {
		t.Fatalf("failed to inherit trusted quote: %+v", inherited)
	}
	if _, closed := loadTopicManualCloseLocked(sp.db)[topic]; closed {
		t.Fatal("new delivery did not persist reopening")
	}
	noTopic := ownerBotTopicReply(t, fixture, unrelated, "", "", http.StatusOK)
	if noTopic.MainChatTopic != "" || noTopic.MainChatAnchor != unrelatedID {
		t.Fatalf("no-reference question inherited by adjacency: %+v", noTopic)
	}
	rows, _ := mainChatTopicPage(t, sp, topic, "")
	if len(rows) != 4 || rows[0].ID != firstID || rows[1].Re == nil || rows[1].Re.Entry != firstID ||
		rows[2].ID != followUpID || rows[2].Re == nil || rows[2].Re.Entry != rows[1].ID || rows[3].Re == nil || rows[3].Re.Entry != followUpID {
		t.Fatalf("wrong linked topic: %+v", rows)
	}
}

func TestOwnerBotTopicNativeReferenceKeepsProjectionAndOrganizerIsolation(t *testing.T) {
	fixture := newBotTestFixture(t)
	sp := fixture.sp
	sp.st.Settings.Paused = true
	_, anchor := ownerBotTopicQuestion(t, fixture, "for-web", "", "Feishu question")
	call := topicsAPI(t, sp)
	res := call(http.MethodPost, "/api/super/say", map[string]string{"text": "Web continuation", "re": anchor, "topic": "Mixed"})
	if res.Code != http.StatusOK {
		t.Fatalf("native say: %d %s", res.Code, res.Body)
	}
	rows, _ := mainChatTopicPage(t, sp, "Mixed", "")
	if len(rows) != 2 || rows[0].ID != anchor || rows[0].Channel != larkBotID || rows[1].Channel != "" ||
		rows[1].Re == nil || rows[1].Re.Entry != anchor {
		t.Fatalf("bad mixed topic: %+v", rows)
	}
	native, _, err := sp.reply(mainThread, "Web answer", anchor, nil, false, nil, nil, "", "", "Other")
	must(t, err)
	if native.Re == nil || native.Re.Entry != anchor || loadMainLarkChatEntry(sp.db, anchor).Topic != "Mixed" {
		t.Fatalf("new reply overwrote the question or lost its quote: %+v", native)
	}
	var duplicate int
	must(t, sp.db.QueryRow(`SELECT count(*) FROM entries WHERE id=?`, anchor).Scan(&duplicate))
	if duplicate != 0 {
		t.Fatal("Feishu projection was copied into entries")
	}
	res = call(http.MethodPost, topicOrganizePath, topicOrganizeRequest{From: "Mixed", To: "Native only"})
	if res.Code != http.StatusOK {
		t.Fatalf("organize: %d %s", res.Code, res.Body)
	}
	rows, _ = mainChatTopicPage(t, sp, "Mixed", "")
	if len(rows) != 1 || rows[0].ID != anchor {
		t.Fatalf("organizer changed the Feishu row: %+v", rows)
	}
}

func TestOwnerBotTopicRetryAndReopenDatabase(t *testing.T) {
	fixture := newBotTestFixture(t)
	sp := fixture.sp
	sp.st.Settings.Paused = true
	trigger, anchor := ownerBotTopicQuestion(t, fixture, "retry-ask", "", "Will retry")
	fixture.sendError.Store(extproto.Errorf(extproto.ErrNotReady, "try later"))
	out := ownerBotTopicReply(t, fixture, trigger, "Retry", "", http.StatusOK)
	if out.State != outPending || out.MainChatAnchor != anchor || out.MainChatTopic != "Retry" ||
		loadMainLarkChatEntry(sp.db, anchor).Topic != "" {
		t.Fatalf("attempt was filed before delivery: %+v", out)
	}
	db, err := openDB(filepath.Join(sp.dir, "herd.db"))
	must(t, err)
	t.Cleanup(func() { db.Close() })
	reopenedStore := &extStore{db: db}
	reloaded, err := reopenedStore.readOut(out.Ref)
	must(t, err)
	if reloaded == nil || reloaded.MainChatTopic != "Retry" || reloaded.MainChatAnchor != anchor {
		t.Fatalf("outbox anchor/topic did not survive reopening the database: %+v", reloaded)
	}
	fixture.sendError.Store(nil)
	fixture.h.retrySends(fixture.run)
	must(t, fixture.h.delivered(fixture.run, extproto.Delivery{Ref: out.Ref, State: extproto.DeliverySent}))
	reloaded, err = reopenedStore.readOut(out.Ref)
	must(t, err)
	if reloaded == nil || reloaded.State != extproto.DeliverySent {
		t.Fatalf("retry did not finish: %+v", reloaded)
	}
	restarted := &Super{db: db}
	stats, err := readMainLarkTopicStats(db)
	must(t, err)
	if len(stats) != 1 || stats[0].count != 2 || stats[0].name != "Retry" || !stats[0].latest.Equal(reloaded.DoneAt) {
		t.Fatalf("persisted topic counts from restarted DB: %+v", stats)
	}
	if topic := restarted.mainLarkTriggerTopicLocked(trigger); topic != "Retry" {
		t.Fatalf("recovered topic hint = %q", topic)
	}
}

func TestOwnerBotTopicMixedTimeCursor(t *testing.T) {
	sp, db, _ := newPendingTestEnv(t)
	const topic = "Timeline"
	base := time.Date(2026, 1, 1, 12, 0, 0, 0, time.UTC)
	tx, err := db.Begin()
	must(t, err)
	defer tx.Rollback()
	for n := range topicReadLimit + 5 {
		entry := &Entry{Role: "user", Text: "Paged question", Topic: topic, At: base.Add(time.Duration(n/3) * time.Nanosecond)}
		if n%2 == 0 {
			entry.ID, entry.Thread = sp.st.nextID("e"), mainThread
			must(t, writeEntry(tx, entry))
		} else {
			entry.At = base.Add(time.Duration(n/4) * time.Nanosecond)
			_, err := sp.writeMainLarkChat(tx, "fake-conv", fmt.Sprintf("in:test-%d", n), entry, true)
			must(t, err)
		}
	}
	must(t, tx.Commit())
	recent, cursor := mainChatTopicPage(t, sp, topic, "")
	earlier, last := mainChatTopicPage(t, sp, topic, cursor)
	if len(recent) != topicReadLimit || len(earlier) != 5 || last != "" || cursor != recent[0].ID {
		t.Fatalf("wrong pagination: recent=%d earlier=%d cursor=%q last=%q", len(recent), len(earlier), cursor, last)
	}
	all := append(earlier, recent...)
	seen := map[string]bool{}
	for idx, entry := range all {
		if seen[entry.ID] || (idx > 0 && compareMainChatTime(all[idx-1], entry) >= 0) {
			t.Fatalf("duplicate or unordered entry at %d: %+v", idx, entry)
		}
		seen[entry.ID] = true
	}
}
