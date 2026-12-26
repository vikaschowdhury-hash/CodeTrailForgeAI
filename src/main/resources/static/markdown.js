"use strict";
/*
 * Minimal, dependency-free Markdown renderer for AI answers.
 *
 * Model output is untrusted. This file therefore never builds HTML strings: parse() turns text into plain data
 * (blocks and inline nodes) and render() creates elements with createElement/createTextNode only. Raw HTML, links,
 * images and every unsupported syntax stay literal text. Supported: headings, paragraphs, **bold**, `inline code`,
 * bullet and numbered lists (one level), fenced code blocks and [S<n>] source citations.
 * Limitation: no nested lists, tables, italics, links or blockquotes.
 */
(function (root) {
  const MAX_CHARS = 20000;
  const HEADING = /^ {0,3}(#{1,6})[ \t]+(.*?)[ \t#]*$/;
  const FENCE = /^ {0,3}```/;
  const BULLET = /^ {0,3}[-*+][ \t]+(.*)$/;
  const NUMBERED = /^ {0,3}\d{1,9}[.)][ \t]+(.*)$/;
  const CITATION = /^\[(S\d{1,6})\]/;

  /** Splits one line of text into text, strong, code and cite nodes. */
  function parseInline(text) {
    const nodes = [];
    let buffer = "";
    const flush = () => { if (buffer) { nodes.push({ type: "text", text: buffer }); buffer = ""; } };
    let i = 0;
    while (i < text.length) {
      const ch = text[i];
      if (ch === "`") {
        const end = text.indexOf("`", i + 1);
        if (end > i + 1) { flush(); nodes.push({ type: "code", text: text.slice(i + 1, end) }); i = end + 1; continue; }
      } else if (ch === "*" && text.startsWith("**", i)) {
        const end = text.indexOf("**", i + 2);
        if (end > i + 2) { flush(); nodes.push({ type: "strong", children: parseInline(text.slice(i + 2, end)) }); i = end + 2; continue; }
      } else if (ch === "[") {
        const m = CITATION.exec(text.slice(i, i + 12));
        if (m) { flush(); nodes.push({ type: "cite", id: m[1] }); i += m[0].length; continue; }
      }
      buffer += ch;
      i++;
    }
    flush();
    return nodes;
  }

  /** Parses Markdown into a list of block objects. Never throws for any string input. */
  function parse(input) {
    const lines = String(input == null ? "" : input).slice(0, MAX_CHARS).replace(/\r\n?/g, "\n").split("\n");
    const blocks = [];
    let paragraph = [];
    let list = null;
    const endParagraph = () => { if (paragraph.length) { blocks.push({ type: "paragraph", inlines: parseInline(paragraph.join(" ")) }); paragraph = []; } };
    const endList = () => { if (list) { blocks.push(list); list = null; } };
    for (let n = 0; n < lines.length; n++) {
      const line = lines[n];
      if (FENCE.test(line)) {
        endParagraph(); endList();
        const code = [];
        n++;
        while (n < lines.length && !FENCE.test(lines[n])) { code.push(lines[n]); n++; }
        blocks.push({ type: "code", text: code.join("\n") });
        continue;
      }
      if (line.trim() === "") { endParagraph(); endList(); continue; }
      const heading = HEADING.exec(line);
      if (heading) { endParagraph(); endList(); blocks.push({ type: "heading", level: heading[1].length, inlines: parseInline(heading[2]) }); continue; }
      const bullet = BULLET.exec(line);
      const numbered = bullet ? null : NUMBERED.exec(line);
      const item = bullet || numbered;
      if (item) {
        endParagraph();
        const ordered = Boolean(numbered);
        if (list && list.ordered !== ordered) endList();
        if (!list) list = { type: "list", ordered, items: [] };
        list.items.push(parseInline(item[1]));
        continue;
      }
      if (list && /^ {2,}\S/.test(line)) {
        const last = list.items.length - 1;
        list.items[last] = list.items[last].concat([{ type: "text", text: " " }], parseInline(line.trim()));
        continue;
      }
      endList();
      paragraph.push(line.trim());
    }
    endParagraph(); endList();
    return blocks;
  }

  /**
   * Builds DOM nodes for inline nodes.
   * onCite(id) returns a click handler for known ids, or null when the id is not a source of this answer.
   */
  function renderInlines(doc, parent, nodes, resolveCite) {
    nodes.forEach(node => {
      if (node.type === "text") {
        parent.append(doc.createTextNode(node.text));
      } else if (node.type === "code") {
        const code = doc.createElement("code"); code.textContent = node.text; parent.append(code);
      } else if (node.type === "strong") {
        const strong = doc.createElement("strong"); renderInlines(doc, strong, node.children, resolveCite); parent.append(strong);
      } else if (node.type === "cite") {
        const label = "[" + node.id + "]";
        const handler = resolveCite ? resolveCite(node.id) : null;
        if (handler) {
          const button = doc.createElement("button");
          button.type = "button"; button.className = "cite"; button.textContent = label;
          button.setAttribute("aria-label", "Show source " + node.id);
          button.addEventListener("click", handler);
          parent.append(button);
        } else {
          const span = doc.createElement("span"); span.className = "cite unresolved"; span.textContent = label;
          span.title = "No matching source evidence"; parent.append(span);
        }
      }
    });
  }

  /** Renders parsed blocks into container using only safe DOM construction. */
  function render(doc, container, blocks, resolveCite) {
    blocks.forEach(block => {
      if (block.type === "heading") {
        const h = doc.createElement("h" + Math.min(block.level + 2, 6)); renderInlines(doc, h, block.inlines, resolveCite); container.append(h);
      } else if (block.type === "paragraph") {
        const p = doc.createElement("p"); renderInlines(doc, p, block.inlines, resolveCite); container.append(p);
      } else if (block.type === "list") {
        const list = doc.createElement(block.ordered ? "ol" : "ul");
        block.items.forEach(inlines => { const li = doc.createElement("li"); renderInlines(doc, li, inlines, resolveCite); list.append(li); });
        container.append(list);
      } else if (block.type === "code") {
        const pre = doc.createElement("pre"); const code = doc.createElement("code"); code.textContent = block.text; pre.append(code); container.append(pre);
      }
    });
    return container;
  }

  const api = { parse, render, parseInline };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  root.CTFMarkdown = api;
})(typeof window !== "undefined" ? window : globalThis);
