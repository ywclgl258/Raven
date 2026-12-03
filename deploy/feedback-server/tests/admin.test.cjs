const assert = require("node:assert/strict");
const { readFileSync } = require("node:fs");
const { join } = require("node:path");
const { test } = require("node:test");
const vm = require("node:vm");

function adminApp(fetch) {
  const nodes = new Map();
  const element = () => ({
    style: {}, value: "", children: [], listeners: {},
    classList: { add() {}, remove() {} },
    append(...children) { this.children.push(...children); },
    replaceChildren(...children) { this.children = children; },
    addEventListener(type, listener) { this.listeners[type] = listener; },
    set id(id) { nodes.set(id, this); },
  });
  const document = {
    createElement: element,
    getElementById(id) {
      if (!nodes.has(id)) nodes.set(id, element());
      return nodes.get(id);
    },
  };
  const app = vm.createContext({ document, fetch, URLSearchParams });
  vm.runInContext(readFileSync(join(__dirname, "../static/admin.js"), "utf8"), app);
  return { app, nodes, node: id => document.getElementById(id) };
}

const response = (data) => ({ ok: true, json: async () => data });

test("late details and saves cannot replace the selected ticket", async () => {
  const responses = new Map();
  const posts = [];
  const fetch = (path, options) => {
    if (options.method === "POST") {
      posts.push({ path, body: JSON.parse(options.body) });
      return new Promise(resolve => responses.set("save", () => resolve(response({}))));
    }
    if (path.includes("/tickets/")) {
      return new Promise(resolve => responses.set(path, () => resolve(response({
        ticket: { id: path.split("/").pop(), status: "new", priority: "normal" },
      }))));
    }
    return Promise.resolve(response({ items: [], total: 0 }));
  };
  const { app, nodes } = adminApp(fetch);
  const a = app.openTicket("A");
  const b = app.openTicket("B");
  responses.get("/api/admin/tickets/B")();
  await b;
  const bNote = nodes.get("editNote");
  responses.get("/api/admin/tickets/A")();
  await a;
  assert.equal(nodes.get("editNote"), bNote);
  bNote.value = "edited on B";
  const save = nodes.get("save").listeners.click();
  const c = app.openTicket("C");
  responses.get("/api/admin/tickets/C")();
  await c;
  const cNote = nodes.get("editNote");
  responses.get("save")();
  await save;
  assert.equal(posts[0].path, "/api/admin/tickets/B");
  assert.equal(posts[0].body.adminNote, "edited on B");
  assert.equal(nodes.get("editNote"), cNote);
});

test("pagination sends offsets and a late filter cannot replace newer results", async () => {
  const pending = [];
  const { node } = adminApp(path => {
    if (path === "/api/admin/session") return Promise.resolve(response({}));
    return new Promise(resolve => pending.push({ path, resolve }));
  });
  const last = () => pending.at(-1);
  const params = () => new URL(last().path, "https://example.invalid").searchParams;
  const card = () => node("list").children[0].children[0].textContent;
  const page = (id, total) => response({ items: [{ id }], total });

  await new Promise(resolve => setImmediate(resolve));
  assert.equal(params().get("offset"), "0");
  assert.equal(params().get("limit"), "80");
  last().resolve(page("first", 81));
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(node("previousPage").disabled, true);
  assert.equal(node("nextPage").disabled, false);

  const older = node("nextPage").listeners.click();
  assert.equal(params().get("offset"), "80");
  last().resolve(page("oldest", 81));
  await older;
  assert.equal(card(), "oldest");
  assert.equal(node("previousPage").disabled, false);
  assert.equal(node("nextPage").disabled, true);

  const previous = node("previousPage").listeners.click();
  assert.equal(params().get("offset"), "0");
  last().resolve(page("first", 81));
  await previous;
  const next = node("nextPage").listeners.click();
  last().resolve(page("oldest", 81));
  await next;

  node("query").value = "older query";
  const stale = node("query").listeners.input();
  const olderRequest = last();
  assert.equal(params().get("offset"), "0");
  node("query").value = "new query";
  const latest = node("query").listeners.input();
  assert.equal(params().get("q"), "new query");
  last().resolve(page("new match", 1));
  await latest;
  olderRequest.resolve(page("obsolete match", 100));
  await stale;
  assert.equal(card(), "new match");
  assert.equal(node("nextPage").disabled, true);
});
