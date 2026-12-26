"use strict";
// Run with: node --test src/test/js   (Node 18+; no packages needed). Also covered by the Java guard test for
// forbidden DOM APIs. These tests use a tiny fake DOM so nothing can execute or be parsed as HTML.
const test = require("node:test");
const assert = require("node:assert");
const md = require("../../main/resources/static/markdown.js");

class Node_ { constructor(tag) { this.tag = tag; this.children = []; this.attrs = {}; this.text = ""; this.listeners = {}; }
  append(...c) { this.children.push(...c); }
  setAttribute(k, v) { this.attrs[k] = v; }
  addEventListener(t, f) { this.listeners[t] = f; }
  set textContent(v) { this.text = v; } }
const doc = { createElement: t => new Node_(t), createTextNode: t => { const n = new Node_("#text"); n.text = t; return n; } };
const flat = n => n.tag === "#text" ? n.text : n.text + n.children.map(flat).join("");
const tags = n => [n.tag, ...n.children.flatMap(tags)];
const renderAll = (text, resolve) => md.render(doc, new Node_("root"), md.parse(text), resolve);

test("supports headings, bold, lists, inline code and fenced code", () => {
  const root = renderAll("# Title\n\nHello **bold** and `code`\n\n- a\n- b\n\n1. one\n2. two\n\n```java\nint x = 1;\n```");
  assert.deepStrictEqual(tags(root).filter(t => t !== "#text"), ["root", "h3", "p", "strong", "code", "ul", "li", "li", "ol", "li", "li", "pre", "code"]);
});

test("raw HTML and script stay literal text", () => {
  const root = renderAll("<script>alert(1)</script> <img src=x onerror=alert(1)> **<b>x</b>**");
  assert.ok(!tags(root).some(t => ["script", "img", "b"].includes(t)));
  assert.ok(flat(root).includes("<script>alert(1)</script>"));
});

test("links, images and javascript URLs are not created", () => {
  const root = renderAll("[click](javascript:alert(1)) ![x](http://evil/x.png)");
  assert.ok(!tags(root).some(t => ["a", "img"].includes(t)));
});

test("fenced code content is never interpreted and an unclosed fence ends at the end", () => {
  const root = renderAll("```\n**not bold** <b>\n[S1]");
  assert.deepStrictEqual(tags(root).filter(t => t !== "#text"), ["root", "pre", "code"]);
  assert.strictEqual(flat(root), "**not bold** <b>\n[S1]");
});

test("citations resolve only for known ids", () => {
  let clicked = null;
  const root = renderAll("See [S1] and [S9].", id => id === "S1" ? () => { clicked = id; } : null);
  const buttons = tags(root).filter(t => t === "button");
  assert.strictEqual(buttons.length, 1);
  const button = root.children[0].children.find(c => c.tag === "button");
  button.listeners.click();
  assert.strictEqual(clicked, "S1");
  assert.ok(root.children[0].children.some(c => c.tag === "span" && c.text === "[S9]"));
});

test("pathological input does not throw", () => {
  for (const s of ["", null, undefined, "`".repeat(5000), "*".repeat(5000), "[S".repeat(3000), "# ".repeat(3000), "\u0000\u202e"]) {
    assert.doesNotThrow(() => renderAll(s));
  }
});

test("very long input is truncated", () => {
  const blocks = md.parse("a\n\n".repeat(50000));
  assert.ok(blocks.length <= 10001);
});
