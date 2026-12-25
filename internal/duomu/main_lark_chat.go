package duomu

import (
	"cmp"
	"database/sql"
	"encoding/json"
	"errors"
	"log"
	"slices"
	"strings"
	"time"

	"github.com/TaoSama/duomu/internal/extproto"
)

const entrySubsecond = `CASE WHEN json_valid(data) THEN
	CAST(round(CAST('0' || substr(data->>'at',20) AS REAL)*1000000000) AS INTEGER)
	ELSE 0 END`

func (sp *Super) insertMainLarkChat(tx *sql.Tx, conv, message, role, text string, at time.Time) (bool, error) {
	return sp.writeMainLarkChat(tx, conv, message, &Entry{Role: role, Text: text, At: at}, false)
}

func (sp *Super) writeMainLarkChat(tx *sql.Tx, conv, message string, entry *Entry, topicEligible bool) (bool, error) {
	next := sp.st.Seq + 1
	entry.ID, entry.Thread, entry.Channel = chatEntryID(int64(next)), mainThread, larkBotID
	data, err := json.Marshal(struct {
		*Entry
		TopicEligible bool `json:"topic_eligible,omitempty"`
	}{entry, topicEligible})
	if err != nil {
		return false, err
	}
	res, err := tx.Exec(`INSERT INTO main_lark_chat(conv,message,n,at,ns,data) VALUES(?,?,?,?,?,?)
		ON CONFLICT(conv,message) DO NOTHING`,
		conv, message, next, entry.At.Unix(), entry.At.Nanosecond(), string(data))
	if err != nil {
		return false, err
	}
	count, err := res.RowsAffected()
	if err != nil || count == 0 {
		return false, err
	}
	sp.st.Seq = next
	return true, writeStateSeq(tx, sp.st.Seq)
}

func (sp *Super) updateMainLarkChatLocked(conv, message, text string) error {
	res, err := sp.db.Exec(`UPDATE main_lark_chat SET data=json_set(data,'$.text',?)
		WHERE conv=? AND message=? AND data->>'text' IS NOT ?`, text, conv, message, text)
	if err != nil {
		return err
	}
	if count, err := res.RowsAffected(); err == nil && count > 0 {
		sp.notifySubscribersLocked()
	}
	return nil
}

func (sp *Super) insertMainLarkReply(tx *sql.Tx, out *OutboxItem) (bool, error) {
	at := out.DoneAt
	if at.IsZero() {
		at = out.At
	}
	text := strings.TrimSpace(strings.TrimSuffix(out.Text, out.Footer))
	if text == "" && len(out.Files) != 0 {
		var names []string
		for _, file := range out.Files {
			names = append(names, file.Name)
		}
		text = "附件：" + strings.Join(names, "、")
	}
	entry := &Entry{Role: "collie", Text: text, At: at}
	if out.MainChatAnchor != "" {
		anchor, err := mainLarkTopicEntry(tx, out.Conv, out.MainChatAnchor)
		if err != nil {
			return false, err
		}
		if anchor != nil && anchor.Role == "user" {
			entry.Re = mainLarkQuote(anchor)
			entry.Topic = cleanTopic(out.MainChatTopic)
		}
	}
	added, err := sp.writeMainLarkChat(tx, out.Conv, "out:"+out.Ref, entry, entry.Re != nil)
	if err != nil || !added || entry.Topic == "" {
		return added, err
	}
	if err := fileMainLarkQuestionTx(tx, entry.Re.Entry, entry.Topic); err != nil {
		return false, err
	}
	_, err = tx.Exec(`UPDATE ext_msgs SET data=json_set(data,'$.topic',?) WHERE conv=? AND id=?`,
		entry.Topic, out.Conv, "out:"+out.Ref)
	return added, err
}

func (h *extHost) settleMainLarkOutbox(out *OutboxItem, from ...string) (bool, error) {
	sp := h.sp
	sp.mu.Lock()
	defer sp.mu.Unlock()
	conv, ok := h.store.conv(out.Conv)
	if !ok || !conv.isBotOwnerDM() {
		return h.store.putOutIfChanged(out, from...)
	}
	tx, err := sp.db.Begin()
	if err != nil {
		return false, err
	}
	defer tx.Rollback()
	if out.MainChatAnchor != "" && out.MainChatTopic == "" {
		out.MainChatTopic, err = mainLarkKnownTopic(tx, out.Conv, out.MainChatAnchor)
		if err != nil {
			return false, err
		}
	}
	changed, err := putOutIfChangedTx(tx, out, from...)
	if err != nil || !changed {
		return changed, err
	}
	seq := sp.st.Seq
	added, err := sp.insertMainLarkReply(tx, out)
	reopen := false
	if added && err == nil && out.DoneAt.After(sp.topicManualClosed[out.MainChatTopic].ClosedAt) {
		var payload string
		payload, reopen, err = sp.manualReopenKVLocked(out.MainChatTopic)
		if err == nil && reopen {
			_, err = tx.Exec(`UPDATE kv SET v=? WHERE k=?`, payload, topicManualCloseKVKey)
		}
	}
	if err == nil {
		err = tx.Commit()
	}
	if err != nil {
		sp.st.Seq = seq
		return false, err
	}
	if added {
		if reopen {
			sp.applyCommittedManualReopenLocked(out.MainChatTopic)
		}
		sp.notifySubscribersLocked()
	}
	return true, nil
}

func (sp *Super) backfillMainLarkChat() error {
	tx, err := sp.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	const marker = "main_lark_chat_backfill_v1"
	var done string
	err = tx.QueryRow(`SELECT v FROM kv WHERE k=?`, marker).Scan(&done)
	if !errors.Is(err, sql.ErrNoRows) {
		return err
	}
	const ownerDMs = `SELECT id FROM ext_convs
		WHERE ext=? AND data->>'kind'='dm' AND data->>'owner'=1`
	var incoming []*InboxMsg
	err = loadRows(tx, `SELECT data FROM ext_msgs WHERE conv IN (`+ownerDMs+`)
		AND data->>'mine'=1 AND coalesce(data->>'sender','')<>''
		AND id NOT LIKE 'out:%' AND data->>'ref' IS NULL ORDER BY at,id`, func(msg *InboxMsg) {
		incoming = append(incoming, msg)
	}, larkBotID)
	if err != nil {
		return err
	}
	var outgoing []*OutboxItem
	err = loadRows(tx, `SELECT data FROM ext_outbox WHERE conv IN (`+ownerDMs+`)
		AND state=? AND coalesce(data->>'manual_human',0)=0 ORDER BY at,ref`, func(out *OutboxItem) {
		outgoing = append(outgoing, out)
	}, larkBotID, extproto.DeliverySent)
	if err != nil {
		return err
	}
	for _, msg := range incoming {
		if _, err := sp.insertMainLarkChat(tx, msg.Conv, "in:"+msg.ID, "user", msg.Text, msg.At); err != nil {
			return err
		}
	}
	for _, out := range outgoing {
		if _, err := sp.insertMainLarkReply(tx, out); err != nil {
			return err
		}
	}
	if _, err := tx.Exec(`INSERT INTO kv(k,v) VALUES(?, '1')`, marker); err != nil {
		return err
	}
	return tx.Commit()
}

func loadMainLarkChatEntry(db *sql.DB, id string) *Entry {
	if db == nil || !strings.HasPrefix(id, "e") || idNum(id) <= 0 {
		return nil
	}
	var entry *Entry
	_ = loadRows(db, `SELECT data FROM main_lark_chat WHERE n=?`, func(found *Entry) {
		if found.ID == id {
			entry = found
		}
	}, idNum(id))
	return entry
}

func compareMainChatTime(left, right *Entry) int {
	if byTime := left.At.Compare(right.At); byTime != 0 {
		return byTime
	}
	return cmp.Compare(idNum(left.ID), idNum(right.ID))
}

func (sp *Super) mergeMainLarkSnapshot(entries []*Entry, earlier bool) ([]*Entry, bool) {
	if sp.db == nil {
		return entries, earlier
	}
	var projected []*Entry
	err := loadRows(sp.db, `SELECT data FROM main_lark_chat ORDER BY at DESC, ns DESC, n DESC LIMIT ?`,
		func(entry *Entry) { projected = append(projected, entry) }, superSnapshotEntries+1)
	if err != nil {
		log.Printf("duomu: load owner bot chat: %v", err)
		return entries, earlier
	}
	if len(projected) == 0 {
		return entries, earlier
	}
	merged := append(projected, entries...)
	slices.SortFunc(merged, compareMainChatTime)
	if len(merged) > superSnapshotEntries {
		return merged[len(merged)-superSnapshotEntries:], true
	}
	return merged, earlier
}

func mainLarkChatExists(db *sql.DB) bool {
	var exists bool
	_ = db.QueryRow(`SELECT EXISTS(SELECT 1 FROM main_lark_chat)`).Scan(&exists)
	return exists
}

func mainChatPage(db *sql.DB, cursor int64, newer, inclusive bool, limit int) ([]*Entry, error) {
	if !mainLarkChatExists(db) {
		return mainEntryPage(db, cursor, newer, inclusive, limit)
	}
	at, ns, err := mainChatCursorTime(db, cursor)
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return nil, err
	}
	direction, op := " DESC", "<"
	if newer {
		direction, op = " ASC", ">"
		if inclusive {
			op += "="
		}
	}
	order := " ORDER BY at" + direction + ",ns" + direction + ",n" + direction + " LIMIT ?"
	edge, nativeEdge := "n "+op+" ?", "n "+op+" ?"
	boundary := []any{cursor, limit}
	if err == nil {
		edge = "(at,ns,n) " + op + " (?,?,?)"
		nativeEdge = "(at," + entrySubsecond + ",n) " + op + " (?,?,?)"
		boundary = []any{at, ns, cursor, limit}
	}
	native := `SELECT data,at,` + entrySubsecond + ` AS ns,n FROM entries
		WHERE thread IN ('chat:main','') AND thread=? AND ` + nativeEdge + order
	lark := `SELECT data,at,ns,n FROM main_lark_chat WHERE ` + edge + order
	query := "SELECT data FROM (SELECT * FROM (" + native + ") UNION ALL SELECT * FROM (" + native +
		") UNION ALL SELECT * FROM (" + lark + "))" + order
	args := []any{mainThread}
	args = append(args, boundary...)
	args = append(args, "")
	args = append(args, boundary...)
	args = append(args, boundary...)
	args = append(args, limit)
	entries := make([]*Entry, 0, limit)
	err = loadRows(db, query, func(entry *Entry) { entries = append(entries, entry) }, args...)
	return entries, err
}

func mainChatCursorTime(db *sql.DB, cursor int64) (at, ns int64, err error) {
	err = db.QueryRow(`SELECT at,ns FROM main_lark_chat WHERE n=?
		UNION ALL SELECT at,`+entrySubsecond+` FROM entries WHERE id='e'||?`, cursor, cursor).Scan(&at, &ns)
	return
}
