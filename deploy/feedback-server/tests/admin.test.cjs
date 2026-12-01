const assert = require("node:assert/strict");
const { readFileSync } = require("node:fs");
const { join } = require("node:path");
const { test } = require("node:test");
const vm = require("node:vm");

test("late details and saves cannot replace the selected ticket", async () => {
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
  const responses = new Map();
  const posts = [];
  const response = (data) => ({ ok: true, json: async () => data });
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
    return Promise.resolve(response({ items: [] }));
  };
  const app = vm.createContext({ document, fetch, URLSearchParams });
  vm.runInContext(readFileSync(join(__dirname, "../static/admin.js"), "utf8"), app);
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
