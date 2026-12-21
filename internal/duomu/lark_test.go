package duomu

import (
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
	"unicode/utf8"
)

// A fake lark-cli: says who is logged in, and writes what it was asked to send.
func fakeLark(t *testing.T) string {
	dir := t.TempDir()
	sent := filepath.Join(dir, "sent")
	script := `#!/bin/sh
if [ "$1" = auth ]; then echo '{"identities":{"bot":{"available":true},"user":{"openId":"ou_test","userName":"T"}}}'; exit 0; fi
printf '%s\n' "$@" >> "` + sent + `"
`
	if err := os.WriteFile(filepath.Join(dir, "lark-cli"), []byte(script), 0o755); err != nil {
		t.Fatal(err)
	}
	t.Setenv("PATH", dir+":"+os.Getenv("PATH"))
	binCache.Delete("lark-cli")
	lark.get(context.Background(), true)
	t.Cleanup(func() { binCache.Delete("lark-cli"); lark.get(context.Background(), true) })
	return sent
}

func TestLarkNotify(t *testing.T) {
	sent := fakeLark(t)
	sp := &Super{st: &State{Settings: Settings{NotifyLark: true, NotifyLevel: "normal"}}}

	// Looking at Collie: held back.
	sp.seenPage("", "http://hub:7788", false, 0)
	sp.queueNotifyLocked(&Entry{Role: "collie", Text: "做完了"})
	flushTestNotifications(sp)
	if _, err := os.Stat(sent); err == nil {
		t.Fatal("sent while you were looking")
	}

	// Away: sent, as the bot, to the logged-in user, with a link.
	sp.seenAt = time.Now().Add(-5 * time.Minute)
	sp.notifyAt = time.Time{}
	sp.queueNotifyLocked(&Entry{Role: "collie", Text: "报告：都好了"})
	flushTestNotifications(sp)
	b, err := os.ReadFile(sent)
	if err != nil {
		t.Fatal("nothing sent")
	}
	got := string(b)
	wantURL := `"default_url":"http://hub:7788/?lk_mobile_jump_to_browser=true&lk_jump_to_browser=true#/collie"`
	for _, want := range []string{"--as\nbot", "--user-id\nou_test", "--msg-type\ninteractive", `"schema":"2.0"`, "报告：都好了", wantURL} {
		if !strings.Contains(got, want) {
			t.Errorf("missing %q in\n%s", want, got)
		}
	}
	if strings.Contains(got, "做完了") {
		t.Error("the held-back message went out later")
	}
}

func TestLarkJumpURLAndTextFallback(t *testing.T) {
	cases := map[string]string{
		"":                                    "",
		"http://hub:7788/#/collie":            "http://hub:7788/?lk_mobile_jump_to_browser=true&lk_jump_to_browser=true#/collie",
		"http://hub:7788":                     "http://hub:7788/?lk_mobile_jump_to_browser=true&lk_jump_to_browser=true",
		"https://collie.example/app?x=1#/p/2": "https://collie.example/app?x=1&lk_mobile_jump_to_browser=true&lk_jump_to_browser=true#/p/2",
	}
	for in, want := range cases {
		got := larkJumpURL(in)
		if got != want {
			t.Fatalf("larkJumpURL(%q) = %q, want %q", in, got, want)
		}
		// Idempotent when called a second time.
		if got2 := larkJumpURL(got); got2 != want {
			t.Fatalf("second larkJumpURL(%q) = %q, want %q", got, got2, want)
		}
	}

	// Plain-text fallback when interactive card is rejected also carries jump params.
	dir := t.TempDir()
	sent := filepath.Join(dir, "sent")
	script := "#!/bin/sh\n" +
		"if [ \"$1\" = auth ]; then echo '{\"identities\":{\"bot\":{\"available\":true},\"user\":{\"openId\":\"ou_test\",\"userName\":\"T\"}}}'; exit 0; fi\n" +
		"for a in \"$@\"; do if [ \"$a\" = interactive ]; then echo 'card rejected' >&2; exit 1; fi; done\n" +
		"printf '%s\\n' \"$@\" >> \"" + sent + "\"\n"
	if err := os.WriteFile(filepath.Join(dir, "lark-cli"), []byte(script), 0o755); err != nil {
		t.Fatal(err)
	}
	t.Setenv("PATH", dir+":"+os.Getenv("PATH"))
	binCache.Delete("lark-cli")
	lark.get(context.Background(), true)
	t.Cleanup(func() { binCache.Delete("lark-cli"); lark.get(context.Background(), true) })

	sp := &Super{st: defaultState()}
	sp.st.Settings.NotifyLark = true
	body := strings.Repeat("完整提示", 20) + "\n\n最后一段"
	opts := []string{strings.Repeat("继续", 12), "暂停"}
	sp.queueNotifyLocked(&Entry{ID: "e1", Role: "collie", Text: body, Options: opts})
	sp.notifyBuf[0].link = "https://hub.example/#/d/e1"
	sp.queueNotifyLocked(&Entry{ID: "e2", Text: "private screen", Ask: &DialogAsk{Choices: []string{"Yes", "No"}}})
	if strings.Contains(noticesText(sp.notifyBuf), "最后一段") {
		t.Fatal("webhook preview unexpectedly expanded")
	}
	if err := larkSend(t.Context(), append([]notice{{text: "降级纯文本"}}, sp.notifyBuf...), "http://hub:7788/#/collie"); err != nil {
		t.Fatalf("larkSend fallback err = %v", err)
	}
	b, err := os.ReadFile(sent)
	if err != nil {
		t.Fatal(err)
	}
	wantLine := "打开 Duomu：http://hub:7788/?lk_mobile_jump_to_browser=true&lk_jump_to_browser=true#/collie"
	for _, want := range []string{wantLine, "降级纯文本", body, "• " + strings.Join(opts, "\n• "), larkJumpURL(sp.notifyBuf[0].link), "Yes / No"} {
		if !strings.Contains(string(b), want) {
			t.Fatalf("plain-text fallback missing %q in:\n%s", want, b)
		}
	}
	if strings.Contains(string(b), "private screen") {
		t.Fatal("dialog screen exposed in fallback")
	}
}

func TestCardSummary(t *testing.T) {
	got := cardSummary([]notice{{text: "写完了"}, {tone: "blocked", text: "测试：**fix-flaky-test** 在等你批准 `go test`"}, {text: "### 后面的"}})
	if want := "测试：fix-flaky-test 在等你批准 go test"; got != want {
		t.Errorf("got %q, want %q", got, want)
	}
	if got := cardSummary([]notice{{text: "\n- **完成**：好了"}}); got != "完成：好了" {
		t.Errorf("got %q", got)
	}
}

func TestQuote(t *testing.T) {
	sp := &Super{st: &State{Workers: map[string]*Worker{"rn": {Name: "rn", Task: "写发布说明"}}}}
	sp.st.Entries = []*Entry{{ID: "e1", Role: "user", Text: "查一下分页\n\n附件：\n/x/a.png\n\n[The human picked where this runs: spawn with --kind codex]"}}
	sp.st.Triggers = []*Trigger{
		{ID: "t1", Source: "chat", Ref: "e1"},
		{ID: "t2", Source: "worker", From: "rn", Ref: "rn"},
		{ID: "t3", Source: "timer", Text: "每天看一眼 CI"},
	}
	cases := map[string]string{"#t1": "你：查一下分页 📎", "e1": "你：查一下分页 📎", "t2": "rn：写发布说明", "t3": "定时：每天看一眼 CI"}
	for id, want := range cases {
		q := sp.quoteLocked(id)
		if q == nil || q.line() != want {
			t.Errorf("%s: got %+v, want %q", id, q, want)
		}
	}
	if sp.quoteLocked("t99") != nil || sp.quoteLocked("") != nil {
		t.Error("unknown ids should give no quote")
	}
}

func TestSayQuote(t *testing.T) {
	sp := &Super{st: &State{Entries: []*Entry{{ID: "e1", Role: "collie", Text: "要我开 PR 吗？"}, {ID: "e2", Role: "user", Text: "先别开"}, {ID: "e3", Role: "event", Text: "w 完成了一轮"}}}}
	if q := sp.sayQuoteLocked("e1"); q == nil || q.line() != "Duomu：要我开 PR 吗？" {
		t.Errorf("got %+v", q)
	}
	if q := sp.sayQuoteLocked("e2"); q == nil || q.line() != "你：先别开" {
		t.Errorf("your own message: got %+v", q)
	}
	if sp.sayQuoteLocked("e3") != nil || sp.sayQuoteLocked("") != nil || sp.sayQuoteLocked("e9") != nil {
		t.Error("only chat messages are quoted")
	}
}

func TestLarkReplyDecisionCard(t *testing.T) {
	body := "**请核对方案**\n\n" + strings.Repeat("这一段需要保留全部细节。", 12) + "\n\n最后请查看 `example` 的结果。"
	opts := []string{strings.Repeat("保留原有设置，", 5) + "完成后再继续", "先查看 [示例] 和 `说明`，再决定下一步"}
	for _, tc := range []struct {
		name    string
		options []string
		check   bool
	}{
		{"options", opts, false},
		{"check", nil, true},
	} {
		t.Run(tc.name, func(t *testing.T) {
			sent := fakeLark(t)
			sp := &Super{st: defaultState(), subs: map[chan struct{}]bool{}}
			sp.st.Settings.NotifyLark = true
			sp.seenURL = "https://hub.example"
			e, warn := sp.Reply(mainThread, body, "", tc.options, tc.check)
			if e == nil || warn != "" {
				t.Fatalf("reply: %v, %s", e, warn)
			}
			flushTestNotifications(sp)
			raw, err := os.ReadFile(sent)
			if err != nil {
				t.Fatal(err)
			}
			_, card, ok := strings.Cut(string(raw), "--content\n")
			var got struct {
				Schema string
				Header struct{ Template string }
				Body   struct {
					Elements []struct {
						Tag, Content string
						Text         struct{ Tag, Content string }
						Behaviors    []struct {
							URL string `json:"default_url"`
						}
					}
				}
			}
			if !ok || json.Unmarshal([]byte(card), &got) != nil || got.Schema != "2.0" || got.Header.Template != "orange" {
				t.Fatalf("bad card: %s", raw)
			}
			els := got.Body.Elements
			if len(els) < 2 || els[0].Tag != "markdown" || !strings.HasSuffix(els[0].Content, "\n"+body) {
				t.Fatalf("missing formatted body: %s", card)
			}
			if tc.check {
				if len(els) != 2 || !strings.Contains(els[0].Content, "需要你看一下") {
					t.Fatalf("unexpected check card: %s", card)
				}
			} else if len(els) != 3 || els[1].Tag != "div" || els[1].Text.Tag != "plain_text" || els[1].Text.Content != "• "+strings.Join(opts, "\n• ") {
				t.Fatalf("missing literal choices: %s", card)
			}
			button := els[len(els)-1]
			if button.Tag != "button" || button.Text.Content != "去处理" || len(button.Behaviors) != 1 || button.Behaviors[0].URL != larkJumpURL(decisionLink(sp.seenURL, e.ID)) {
				t.Fatalf("bad decision button: %+v", button)
			}
		})
	}
}

func TestLarkDecisionBoundaries(t *testing.T) {
	sp := &Super{st: defaultState()}
	sp.st.Settings.NotifyLark = true
	long := "a" + strings.Repeat("🙂", 2000)
	sp.queueNotifyLocked(&Entry{ID: "e1", Role: "collie", Text: long, Check: true})
	card := larkCard(sp.notifyBuf, "")
	if !json.Valid([]byte(card)) || !utf8.ValidString(card) || strings.Contains(card, "�") || !strings.Contains(card, clip(long, 3000)+"（后文已省略）") {
		t.Fatalf("bad long body: %s", card)
	}
	sp.notifyBuf = nil
	sp.queueNotifyLocked(&Entry{ID: "e2", Role: "event", Tone: "blocked", Text: "private screen", Ask: &DialogAsk{Choices: []string{"Yes", "No"}}})
	card = larkCard(sp.notifyBuf, "")
	if strings.Contains(card, "private screen") || !strings.Contains(card, "Yes / No") {
		t.Fatalf("dialog exposed or choices lost: %s", card)
	}
}

func TestLarkRegularAndBlockedCard(t *testing.T) {
	body := "**更新**\n\n" + strings.Repeat("普通段落。", 130)
	for _, tone := range []string{"collie", "blocked"} {
		card := larkCard([]notice{{tone: tone, text: body}}, "https://hub.example")
		var got struct {
			Body struct{ Elements []struct{ Content string } }
		}
		if json.Unmarshal([]byte(card), &got) != nil || len(got.Body.Elements) != 2 || got.Body.Elements[0].Content != clip(body, 1500) || !strings.Contains(card, "打开 Duomu") {
			t.Fatalf("unexpected %s card: %s", tone, card)
		}
	}
}

func TestLarkLongDecisionBatch(t *testing.T) {
	sent := fakeLark(t)
	sp := &Super{st: defaultState()}
	sp.st.Settings.NotifyLark = true
	for _, id := range []string{"first", "second", "third", "fourth"} {
		sp.queueNotifyLocked(&Entry{ID: id, Role: "collie", Check: true, Text: id + strings.Repeat("<", 2000)})
	}
	if err := larkSend(t.Context(), sp.notifyBuf, ""); err != nil {
		t.Fatal(err)
	}
	raw, err := os.ReadFile(sent)
	if err != nil {
		t.Fatal(err)
	}
	cards := strings.Split(string(raw), "--content\n")[1:]
	if len(cards) < 2 {
		t.Fatal("expected long decisions to be split across cards")
	}
	var contents []string
	for _, chunk := range cards {
		card, _, _ := strings.Cut(chunk, "\n")
		encoded, _ := json.Marshal(card)
		var got struct {
			Body struct {
				Elements []struct{ Tag, Content string }
			}
		}
		if len(encoded) > 28*1024 || json.Unmarshal([]byte(card), &got) != nil {
			t.Fatalf("invalid card (%d bytes)", len(encoded))
		}
		for _, el := range got.Body.Elements {
			if el.Tag == "markdown" {
				contents = append(contents, el.Content)
			}
		}
	}
	if len(contents) != len(sp.notifyBuf) {
		t.Fatalf("received %d decisions", len(contents))
	}
	for i, n := range sp.notifyBuf {
		if !strings.HasSuffix(contents[i], n.text) {
			t.Fatalf("missing or reordered decision %s", n.decision)
		}
	}
}
