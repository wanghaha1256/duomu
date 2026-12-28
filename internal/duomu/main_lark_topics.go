package duomu

import (
	"database/sql"
	"errors"
	"strings"
	"time"
)

const mainLarkFiled = `data->>'topic' IS NOT NULL AND data->>'topic'<>''`

type mainLarkTopicReader interface {
	rowQuerier
	QueryRow(string, ...any) *sql.Row
}

func mainLarkQuote(entry *Entry) *Quote {
	who := "Duomu"
	if entry.Role == "user" {
		who = "你"
	}
	return &Quote{Entry: entry.ID, Who: who, Text: clip(entry.Text, 600)}
}

func mainLarkTopicEntry(db mainLarkTopicReader, conv, id string) (*Entry, error) {
	if !strings.HasPrefix(id, "e") || idNum(id) <= 0 {
		return nil, nil
	}
	var entry *Entry
	err := loadRows(db, `SELECT data FROM main_lark_chat WHERE n=?
		AND (?='' OR conv=?) AND data->>'topic_eligible'=1`, func(found *Entry) {
		if found.ID == id {
			entry = found
		}
	}, idNum(id), conv, conv)
	return entry, err
}

func mainLarkKnownTopic(db mainLarkTopicReader, conv, id string) (string, error) {
	seen := map[string]bool{}
	for range topicChainMaxHops + 1 {
		if seen[id] || id == "" {
			break
		}
		seen[id] = true
		entry, err := mainLarkTopicEntry(db, conv, id)
		if err != nil || entry == nil {
			return "", err
		}
		if entry.Topic != "" {
			return entry.Topic, nil
		}
		if entry.Re == nil {
			break
		}
		id = entry.Re.Entry
	}
	return "", nil
}

func mainLarkIncomingAnchor(db mainLarkTopicReader, conv, message string) (string, error) {
	var id string
	err := db.QueryRow(`SELECT data->>'id' FROM main_lark_chat
		WHERE conv=? AND message=? AND data->>'topic_eligible'=1`, conv, "in:"+message).Scan(&id)
	if errors.Is(err, sql.ErrNoRows) {
		return "", nil
	}
	return id, err
}

func mainLarkQuotedMessage(tx *sql.Tx, conv, message string) (*Quote, error) {
	id, err := mainLarkIncomingAnchor(tx, conv, message)
	if err != nil {
		return nil, err
	}
	if id == "" {
		err = tx.QueryRow(`SELECT chat.data->>'id' FROM main_lark_chat chat
			JOIN ext_outbox sent ON sent.conv=chat.conv AND 'out:'||sent.ref=chat.message
			WHERE chat.conv=? AND sent.state='sent' AND sent.data->>'message_id'=?
				AND chat.data->>'topic_eligible'=1`, conv, message).Scan(&id)
		if errors.Is(err, sql.ErrNoRows) {
			return nil, nil
		}
		if err != nil {
			return nil, err
		}
	}
	entry, err := mainLarkTopicEntry(tx, conv, id)
	if entry == nil || err != nil {
		return nil, err
	}
	return mainLarkQuote(entry), nil
}

func fileMainLarkQuestionTx(tx *sql.Tx, id, topic string) error {
	var conv, message string
	err := tx.QueryRow(`UPDATE main_lark_chat SET data=json_set(data,'$.topic',?)
		WHERE n=? AND data->>'id'=? AND message LIKE 'in:%' AND data->>'topic_eligible'=1
		AND NOT (`+mainLarkFiled+`) RETURNING conv, substr(message,4)`, topic, idNum(id), id).Scan(&conv, &message)
	if errors.Is(err, sql.ErrNoRows) {
		return nil
	}
	if err != nil {
		return err
	}
	_, err = tx.Exec(`UPDATE ext_msgs SET data=json_set(data,'$.topic',?) WHERE conv=? AND id=?`, topic, conv, message)
	return err
}

func mainLarkQuestionForTrigger(t *Trigger) (conv, message string) {
	if t == nil || t.effectiveExtSource() != larkBotSource ||
		t.LarkRequest == nil || t.LarkRequest.Actor != larkOwner || t.LarkRequest.Sender == "" {
		return "", ""
	}
	ext, id, ok := channelOf(t.effectiveExtThread())
	if !ok || ext != larkBotID {
		return "", ""
	}
	if t.WatchOriginSource != "" {
		return id, t.WatchOriginMsgID
	}
	return id, t.Ref
}

func fileMainLarkDispatchTx(tx *sql.Tx, worker *Worker) error {
	if worker.Topic == "" || worker.LarkRequestTrigger == "" {
		return nil
	}
	var trigger *Trigger
	if err := loadRows(tx, `SELECT data FROM triggers WHERE id=?`, func(found *Trigger) { trigger = found }, worker.LarkRequestTrigger); err != nil {
		return err
	}
	conv, message := mainLarkQuestionForTrigger(trigger)
	if conv == "" || message == "" {
		return nil
	}
	anchor, err := mainLarkIncomingAnchor(tx, conv, message)
	if err != nil || anchor == "" {
		return err
	}
	return fileMainLarkQuestionTx(tx, anchor, worker.Topic)
}

func (sp *Super) mainLarkTriggerTopicLocked(t *Trigger) string {
	conv, message := mainLarkQuestionForTrigger(t)
	if conv == "" || message == "" || sp.db == nil {
		return ""
	}
	anchor, err := mainLarkIncomingAnchor(sp.db, conv, message)
	if err != nil || anchor == "" {
		return ""
	}
	topic, _ := mainLarkKnownTopic(sp.db, conv, anchor)
	return topic
}

type mainLarkTopicStat struct {
	name   string
	count  int
	latest time.Time
}

func readMainLarkTopicStats(db rowQuerier) ([]mainLarkTopicStat, error) {
	rows, err := db.Query(`SELECT topic, total, at, ns FROM (
		SELECT data->>'topic' AS topic, at, ns,
			count(*) OVER (PARTITION BY data->>'topic') AS total,
			row_number() OVER (PARTITION BY data->>'topic' ORDER BY at DESC,ns DESC,n DESC) AS newest
		FROM main_lark_chat WHERE ` + mainLarkFiled + `
	) WHERE newest=1`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var stats []mainLarkTopicStat
	for rows.Next() {
		var stat mainLarkTopicStat
		var seconds, nanos int64
		if err := rows.Scan(&stat.name, &stat.count, &seconds, &nanos); err != nil {
			return nil, err
		}
		stat.latest = time.Unix(seconds, nanos).UTC()
		stats = append(stats, stat)
	}
	return stats, rows.Err()
}

func latestMainLarkTopicChat(db mainLarkTopicReader, topic string) (time.Time, error) {
	var seconds, nanos int64
	err := db.QueryRow(`SELECT at,ns FROM main_lark_chat WHERE data->>'topic'=? AND `+mainLarkFiled+`
		ORDER BY at DESC,ns DESC,n DESC LIMIT 1`, topic).Scan(&seconds, &nanos)
	if errors.Is(err, sql.ErrNoRows) {
		return time.Time{}, nil
	}
	if err != nil {
		return time.Time{}, err
	}
	return time.Unix(seconds, nanos).UTC(), nil
}
