"""Outgoing mentions in posts and plain messages."""
import unittest

from test_adapter import E, U, protobuf_to_dict, richtext


class OutgoingMentions(unittest.TestCase):
    def assert_mentions(self, rt, expected):
        elements = rt.elements.dictionary
        ids = [eid for eid in elements if elements[eid].tag == richtext.TAG_AT]
        self.assertCountEqual(rt.atIds, ids)
        actual = []
        for eid in rt.atIds:
            prop = E.AtProperty.FromString(elements[eid].property)
            actual.append((prop.userId, prop.content))
        self.assertEqual(actual, expected)

    def test_single_mention_round_trip(self):
        rt = richtext.build(U.L, 'Hi <at user_id="123456789">Alice</at>!')
        self.assert_mentions(rt, [("123456789", "@Alice")])
        paragraph = rt.elements.dictionary[rt.elementIds[0]]
        self.assertEqual(paragraph.childIds[1], rt.atIds[0])
        self.assertEqual(rt.innerText, "Hi @Alice!")
        text, mentions = richtext.to_text_with_mentions(U.L, protobuf_to_dict(rt))
        self.assertEqual(text, rt.innerText)
        self.assertEqual(mentions, [{"user_id": "123456789", "start": 3, "end": 9}])

    def test_attribute_variants_and_defaults(self):
        for tag, uid, display in [
            ("<at id = ' 42 ' > @Bob </at>", "42", "@Bob"),
            ('<at id="42"></at>', "42", "@"),
            ('<at id="9223372036854775807">Max</at>', "9223372036854775807", "@Max"),
        ]:
            with self.subTest(tag=tag):
                rt = richtext.build(U.L, tag)
                self.assert_mentions(rt, [(uid, display)])
                self.assertEqual(rt.innerText, display)

    def test_post_rejects_broadcast_and_overflow_beside_valid_id(self):
        for key in ("id", "user_id"):
            for uid in ("all", "ALL", "9223372036854775808", "9" * 32):
                with self.subTest(key=key, uid=uid):
                    tag = f'<at {key}="{uid}">Everyone</at>'
                    rt = richtext.build(U.L, tag + ' **<at id="42">Bob</at>**')
                    self.assert_mentions(rt, [("42", "@Bob")])
                    self.assertEqual(rt.innerText, tag + " @Bob")

    def test_plain_preserves_legacy_broadcast(self):
        for tag, display in [
            ("<at user_id='ALL'> </at>", "@所有人"),
            ('<at user_id="all">Everyone</at>', "@Everyone"),
        ]:
            with self.subTest(tag=tag):
                rt = richtext.build_plain(U.L, tag)
                self.assert_mentions(rt, [("all", display)])
                self.assertEqual(rt.innerText, display)

    def test_post_broadcast_requires_explicit_opt_in_and_user_id(self):
        tag = '<at user_id="all">Everyone</at>'
        alias = '<at id="all">Alias</at>'
        self.assert_mentions(richtext.build(U.L, tag), [])
        rich = richtext.build(U.L, f"**{tag}** {alias}\n> {tag}\n`{tag}`", allow_broadcast=True)
        self.assert_mentions(rich, [("all", "@Everyone")])
        self.assertEqual(rich.innerText, f"@Everyone {alias}\n{tag}\n{tag}")
        self.assertEqual(dict(rich.elements.dictionary[rich.atIds[0]].style), richtext.BOLD)

    def test_repeated_mentions_with_styles_and_links(self):
        alice = '<at id="123">Alice</at>'
        bob = '<at id="456">@Bob</at>'
        rt = richtext.build(U.L, f"**{alice}** *{bob}* [read](https://example.org) ~~{alice}~~")
        self.assert_mentions(rt, [("123", "@Alice"), ("456", "@Bob"), ("123", "@Alice")])
        self.assertEqual(rt.innerText, "@Alice @Bob read @Alice")
        elements = rt.elements.dictionary
        self.assertEqual([dict(elements[i].style) for i in rt.atIds],
                         [richtext.BOLD, richtext.ITALIC, richtext.STRIKE])
        anchor, = rt.anchorIds
        self.assertEqual(elements[anchor].tag, richtext.TAG_A)
        self.assertEqual(E.AnchorProperty.FromString(elements[anchor].property).href, "https://example.org")

    def test_typed_handles_and_address_stay_text(self):
        text = "@Alice " + "@".join(("sample", "example.invalid"))
        rt = richtext.build(U.L, text)
        self.assert_mentions(rt, [])
        self.assertEqual(rt.innerText, text)

    def test_inline_and_fenced_code_stay_literal(self):
        tag = '<at user_id="123">Alice</at>'
        rt = richtext.build(U.L, f"`{tag}`\n```\n{tag}\n```")
        self.assert_mentions(rt, [])
        self.assertEqual(rt.innerText, tag + "\n" + tag)

    def test_invalid_or_unclosed_tags_stay_text(self):
        for uid in ("ou_xxx", "0", "01", "-1", "abc", "", "9" * 33):
            with self.subTest(uid=uid):
                text = f'<at id="{uid}">Alice</at>'
                self.assertEqual(richtext.inline(text), [("text", text, {})])
        unclosed = '<at user_id="123">Alice'
        self.assertEqual(richtext.inline(unclosed), [("text", unclosed, {})])

    def test_plain_mixed_elements(self):
        prefix = '**Hi** <at id="0">Bob</at> '
        rt = richtext.build_plain(U.L, prefix + '<at id="123">Alice</at><at user_id="all"></at>!')
        self.assert_mentions(rt, [("123", "@Alice"), ("all", "@所有人")])
        self.assertEqual(rt.innerText, prefix + "@Alice@所有人!")
        self.assertEqual(list(rt.elementIds[1:-1]), list(rt.atIds))
        for eid, expected in [(rt.elementIds[0], prefix), (rt.elementIds[-1], "!")]:
            el = rt.elements.dictionary[eid]
            self.assertEqual(el.tag, richtext.TAG_TEXT)
            self.assertEqual(E.TextProperty.FromString(el.property).content, expected)

    def test_plain_without_mentions_keeps_one_element(self):
        for text in ("", "**literal** @Alice", '<at id="abc">Bob</at>', '<at id="123">Bob'):
            with self.subTest(text=text):
                rt = richtext.build_plain(U.L, text)
                self.assert_mentions(rt, [])
                self.assertEqual(rt.innerText, text)
                self.assertEqual(list(rt.elementIds), ["1"])
                el = rt.elements.dictionary["1"]
                self.assertEqual(el.tag, richtext.TAG_TEXT)
                self.assertEqual(E.TextProperty.FromString(el.property).content, text)
