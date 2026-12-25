package duomu

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/TaoSama/duomu/internal/extproto"
)

func TestOwnerBotChatRealtimeRoutingAndQuote(t *testing.T) {
	fixture := newBotTestFixture(t)
	sp := fixture.sp
	sp.st.Settings.Paused = true
	sp.st.Settings.NotifyLark = true
	stream := httptest.NewServer(http.HandlerFunc(sp.s.streamState))
	defer stream.Close()
	ctx, cancel := context.WithTimeout(t.Context(), 10*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, stream.URL, nil)
	must(t, err)
	resp, err := stream.Client().Do(req)
	must(t, err)
	defer resp.Body.Close()
	scanner := bufio.NewScanner(resp.Body)
	scanner.Buffer(make([]byte, 0, 64<<10), 2<<20)
	var snapshot superView
	nextFrame := func(count int) []*Entry {
		t.Helper()
		var event string
		for scanner.Scan() {
			line := scanner.Text()
			if strings.HasPrefix(line, "event: ") {
				event = strings.TrimPrefix(line, "event: ")
			}
			raw, ok := strings.CutPrefix(line, "data: ")
			if !ok || event != "super" {
				continue
			}
			snapshot = superView{}
			must(t, json.Unmarshal([]byte(raw), &snapshot))
			if rows := larkChatRows(snapshot.Entries); len(rows) == count {
				return rows
			}
		}
		t.Fatalf("did not receive frame with %d Feishu rows: %v", count, scanner.Err())
		return nil
	}
	nextFrame(0)
	in := extproto.Message{ChatID: botDM, ChatKind: "dm", ID: "owner-request", Sender: botOwner, Text: "owner asks"}
	botReceive(t, fixture.bot, in)
	received := nextFrame(1)[0]
	if received.Role != "user" || received.Thread != mainThread || received.Text != in.Text {
		t.Fatalf("wrong inbound row: %+v", received)
	}
	conv := convID(larkBotID, botDM)
	thread := "ext:" + conv
	sp.mu.Lock()
	triggers := slices.Clone(sp.st.Triggers)
	sp.mu.Unlock()
	if len(triggers) != 1 || triggers[0].Thread != thread || triggers[0].Source != larkBotSource {
		t.Fatalf("wrong routed triggers: %+v", triggers)
	}
	reply := httptest.NewRecorder()
	sp.s.superReply(reply, httptest.NewRequest(http.MethodPost, "/api/super/reply", strings.NewReader(fmt.Sprintf(
		`{"thread":%q,"re":%q,"text":"bot answers","topic":"  Release \n review  "}`, thread, triggers[0].ID))))
	if reply.Code != http.StatusOK {
		t.Fatalf("reply status %d: %s", reply.Code, reply.Body)
	}
	rows := nextFrame(2)
	sent := rows[1]
	if rows[0].ID != received.ID || sent.Role != "collie" || sent.Text != "bot answers" || sent.Thread != mainThread {
		t.Fatalf("wrong outbound row: %+v", sent)
	}
	if rows[0].Topic != "Release review" || sent.Topic != rows[0].Topic || sent.Re == nil || sent.Re.Entry != received.ID ||
		len(snapshot.Topics) != 1 || snapshot.Topics[0].Count != 2 || snapshot.Topics[0].Name != sent.Topic ||
		!snapshot.Topics[0].LastChatAt.Equal(sent.At) || len(snapshot.Pending) != 0 {
		t.Fatalf("wrong SSE topic: question=%+v answer=%+v topics=%+v", rows[0], sent, snapshot.Topics)
	}
	list, err := sp.listTopics(ctx, 10)
	must(t, err)
	if len(list) != 1 || list[0].Entries != 2 || list[0].Topic != sent.Topic || !list[0].LastAt.Equal(sent.At) {
		t.Fatalf("wrong topic list: %+v", list)
	}
	transport := <-fixture.sends
	if transport.Chat != botDM {
		t.Fatalf("wrong send target: %+v", transport)
	}
	must(t, fixture.h.delivered(fixture.run, extproto.Delivery{Ref: transport.Ref, State: extproto.DeliverySent}))
	botReceive(t, fixture.bot, in)
	forged := true
	botReceive(t, fixture.bot, extproto.Message{ChatID: botDM, ChatKind: "dm", ID: "same-dm-visitor", Sender: "visitor", Owner: &forged, Text: "not the owner"})
	botReceive(t, fixture.bot, extproto.Message{ChatID: "app-1/other-dm", ChatKind: "dm", ID: "visitor", Sender: "visitor", Owner: &forged, Text: "someone else"})
	botReceive(t, fixture.bot, extproto.Message{ChatID: botGroup, ChatKind: chatGroup, ID: "group", Sender: botOwner, Text: "group message"})
	botReceive(t, fixture.account, extproto.Message{ChatID: "personal-dm", ChatKind: "dm", ID: "personal", Sender: botOwner, Owner: &forged, Text: "personal connector"})

	read := httptest.NewRecorder()
	sp.s.superSnapshot(read, httptest.NewRequest(http.MethodGet, "/api/super?startup=1", nil))
	must(t, json.Unmarshal(read.Body.Bytes(), &snapshot))
	if got := larkChatRows(snapshot.Entries); len(got) != 2 || got[0].ID != received.ID || got[1].ID != sent.ID {
		t.Fatalf("snapshot does not match SSE: %+v", got)
	}
	if inbox := fixture.h.store.msgs(conv, time.Time{}); len(inbox) != 3 {
		t.Fatalf("unexpected inbox history: %d rows", len(inbox))
	}
	sp.mu.Lock()
	if len(sp.st.Triggers) != 1 || len(sp.st.Entries) != 0 || len(sp.notifyBuf) != 0 {
		t.Errorf("projection entered scheduler, normal history or notifications: %d triggers, %d entries, %d notices",
			len(sp.st.Triggers), len(sp.st.Entries), len(sp.notifyBuf))
	}
	memory := sp.snapshotForMessagesLocked()
	sp.mu.Unlock()
	turns, err := collectConversationTurns(memory, recentMessages)
	must(t, err)
	if len(turns) != 0 {
		t.Fatalf("Feishu projection must not add turns to router memory: %+v", turns)
	}
	must(t, sp.Pin(sent.ID, true))
	select {
	case extra := <-fixture.sends:
		t.Fatalf("duplicate external send: %+v", extra)
	default:
	}
	for _, quote := range []string{sent.ID, ""} {
		say := httptest.NewRecorder()
		sp.s.superSay(say, httptest.NewRequest(http.MethodPost, "/api/super/say", strings.NewReader(fmt.Sprintf(
			`{"text":"continue in main","re":%q}`, quote))))
		if say.Code != http.StatusOK {
			t.Fatalf("say status %d: %s", say.Code, say.Body)
		}
	}
	sp.mu.Lock()
	defer sp.mu.Unlock()
	web, plain := sp.st.Entries[0], sp.st.Entries[1]
	if web.Thread != mainThread || web.Channel != "" || web.Topic != sent.Topic || web.Re == nil || web.Re.Entry != sent.ID ||
		web.Re.Text != "bot answers" || plain.Re != nil || plain.Thread != mainThread ||
		sp.st.Triggers[1].Thread != mainThread || !strings.Contains(sp.st.Triggers[1].Text, `"bot answers"`) {
		t.Fatalf("main composer did not preserve its route and quote: %+v %+v", web, sp.st.Triggers[1])
	}
}

func larkChatRows(entries []*Entry) []*Entry {
	var rows []*Entry
	for _, entry := range entries {
		if entry.Channel == larkBotID {
			rows = append(rows, entry)
		}
	}
	return rows
}

func TestOwnerBotChatBackfillAndCompletePaging(t *testing.T) {
	sp, db, request := newPendingTestEnv(t)
	base := time.Date(2026, 1, 1, 12, 0, 0, 0, time.UTC)
	owner := InboxConv{ID: convID(larkBotID, botDM), Ext: larkBotID, Chat: botDM, Kind: "dm", Owner: true, On: true}
	group := InboxConv{ID: convID(larkBotID, botGroup), Ext: larkBotID, Chat: botGroup, Kind: chatGroup, Owner: true}
	account := InboxConv{ID: convID(larkxID, "foreign"), Ext: larkxID, Kind: "dm", Owner: true}
	visitor := InboxConv{ID: convID(larkBotID, "visitor"), Ext: larkBotID, Kind: "dm"}
	history := []InboxConv{owner, group, account, visitor}
	for _, conv := range history {
		must(t, putInboxConv(db, &conv))
		_, err := putInboxMsg(db, InboxMsg{Conv: conv.ID, ID: "legacy", Sender: "fixture", Mine: true, Text: "legacy owner", At: base})
		must(t, err)
	}
	store := newExtStore(db)
	for _, out := range []OutboxItem{
		{Ref: "sent", Conv: owner.ID, State: extproto.DeliverySent, At: base, DoneAt: base.Add(time.Nanosecond), Text: "old reply"},
		{Ref: "deferred", Conv: owner.ID, State: extproto.DeliveryDeferred, At: base, Text: "not confirmed"},
		{Ref: "manual", Conv: owner.ID, State: extproto.DeliverySent, At: base, Text: "not Duomu", ManualHuman: true},
		{Ref: "group", Conv: group.ID, State: extproto.DeliverySent, At: base, Text: "not owner DM"},
	} {
		must(t, store.putOut(&out))
	}
	_, err := putInboxMsg(db, InboxMsg{Conv: owner.ID, ID: "legacy-nonowner", Sender: "visitor", Text: "unverified", At: base})
	must(t, err)
	tx, err := db.Begin()
	must(t, err)
	native := &Entry{ID: sp.st.nextID("e"), Thread: mainThread, Role: "user", Text: "native", At: base.Add(2 * time.Nanosecond).In(time.FixedZone("test", 8*3600))}
	must(t, writeEntry(tx, native))
	must(t, writeStateSeq(tx, sp.st.Seq))
	must(t, tx.Commit())
	must(t, sp.backfillMainLarkChat())
	seq := sp.st.Seq
	must(t, sp.backfillMainLarkChat())
	if sp.st.Seq != seq || seq != int(idNum(native.ID))+2 {
		t.Fatalf("wrong backfill count or duplicate sequence: %d", sp.st.Seq)
	}
	tx, err = db.Begin()
	must(t, err)
	for index := 0; index < chatHistoryPageSize+5; index++ {
		_, err := sp.insertMainLarkChat(tx, owner.ID, fmt.Sprintf("in:sample-%d", index), "user", fmt.Sprintf("sample %d", index),
			base.Add(time.Duration(index+1)*time.Second))
		must(t, err)
	}
	must(t, tx.Commit())
	nextState, err := loadState(db)
	must(t, err)
	sp.st = nextState
	if len(nextState.Entries) != 1 || nextState.Entries[0].Text != "native" || nextState.Seq != seq+chatHistoryPageSize+5 {
		t.Fatalf("projection polluted native or lost sequence on reload: %+v", nextState.Entries)
	}
	page := func(query string) struct {
		Entries       []*Entry
		Before, After string
		More, Newer   bool
	} {
		t.Helper()
		rec := request(http.MethodGet, "/api/super/earlier?"+query, nil)
		if rec.Code != http.StatusOK {
			t.Fatalf("page %s: %d %s", query, rec.Code, rec.Body)
		}
		var result struct {
			Entries       []*Entry
			Before, After string
			More, Newer   bool
		}
		must(t, json.Unmarshal(rec.Body.Bytes(), &result))
		return result
	}
	initial := request(http.MethodGet, "/api/super", nil)
	var snapshot superView
	must(t, json.Unmarshal(initial.Body.Bytes(), &snapshot))
	anchor := snapshot.Entries[len(snapshot.Entries)-1].ID
	recent := page("before=" + anchor)
	old := page("before=" + recent.Before)
	all := append(append(old.Entries, recent.Entries...), snapshot.Entries[len(snapshot.Entries)-1])
	if !recent.More || old.More || len(recent.Entries) != chatHistoryPageSize || len(all) != chatHistoryPageSize+8 ||
		all[0].Text != "legacy owner" || all[1].Text != "old reply" || all[2].ID != native.ID {
		t.Fatalf("unexpected complete timeline (%d): %+v", len(all), old)
	}
	seen := map[string]bool{}
	for index, entry := range all {
		if seen[entry.ID] || (index > 0 && compareMainChatTime(all[index-1], entry) >= 0) {
			t.Fatalf("duplicate or unordered at %d: %+v", index, entry)
		}
		seen[entry.ID] = true
	}
	jump := page("around=" + all[1].ID)
	if jump.Entries[1].ID != all[1].ID || !jump.Newer {
		t.Fatalf("wrong around window: %+v", jump)
	}
	newer := page("after=" + jump.After)
	if newer.Entries[0].ID != all[len(jump.Entries)].ID || newer.After != anchor || newer.Newer {
		t.Fatalf("wrong newer window: %+v", newer)
	}
}
