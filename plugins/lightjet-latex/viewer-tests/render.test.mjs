// Renders whole documents with the real latex.js in headless Chrome, so a block that latex.js drops or a command
// that leaks into the text fails here, not only in the app. Skipped when Chrome is not installed.
import assert from "node:assert/strict";
import { execFile } from "node:child_process";
import { existsSync, readFileSync } from "node:fs";
import { mkdtemp, rm } from "node:fs/promises";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { extname, join } from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const root = fileURLToPath(new URL("..", import.meta.url));
const chrome = [
  process.env.LIGHTJET_TEST_CHROME,
  "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
  "/Applications/Chromium.app/Contents/MacOS/Chromium",
  "/usr/bin/google-chrome",
  "/usr/bin/chromium",
].find(path => path && existsSync(path));

const types = { ".html": "text/html", ".mjs": "text/javascript", ".js": "text/javascript", ".css": "text/css", ".tex": "text/plain" };

async function render(fixtures) {
  const server = createServer((request, response) => {
    const path = join(root, decodeURIComponent(new URL(request.url, "http://localhost").pathname));
    if (!path.startsWith(root) || !existsSync(path)) {
      response.writeHead(404).end();
      return;
    }
    response.writeHead(200, { "content-type": types[extname(path)] ?? "application/octet-stream" }).end(readFileSync(path));
  });
  await new Promise(resolve => server.listen(0, "127.0.0.1", resolve));
  const profile = await mkdtemp(join(tmpdir(), "lightjet-render-"));
  try {
    const results = {};
    for (const fixture of fixtures) {
      const url = `http://127.0.0.1:${server.address().port}/viewer-tests/render.html?f=fixtures/render/${fixture}`;
      const dom = await new Promise((resolve, reject) => execFile(chrome, [
        "--headless=new", "--disable-gpu", "--no-first-run", `--user-data-dir=${profile}`, "--virtual-time-budget=15000", "--dump-dom", url,
      ], { maxBuffer: 64 * 1024 * 1024, timeout: 60_000 }, (error, stdout) => error ? reject(error) : resolve(stdout)));
      const json = /<pre id="out">([\s\S]*?)<\/pre>/.exec(dom)?.[1];
      results[fixture] = JSON.parse(json.replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&quot;/g, "\"").replace(/&amp;/g, "&"));
    }
    return results;
  }
  finally {
    server.close();
    await rm(profile, { recursive: true, force: true });
  }
}

// Each fixture mirrors a real document that once rendered wrong: text that must show, and text that must not leak.
const cases = {
  "homework-header.tex": {
    shows: ["Course Title", "Homework #4", "Instructor: Prof. Example", "Student Example", "Warm‐up Problem", "nested item", "First answer", "Second answer", "Right."],
    hides: ["\\homework", "\\vbox", "\\hbox", "to 6.50in", "2mm", "4mm", "\\markboth", "%%%"],
  },
  "math-spacing.tex": {
    shows: ["Problem 1", "Text spaces"],
    hides: ["\\;", "\\:", "\\>", "\\|", "@{"],
  },
  "input-preamble.tex": {
    shows: ["08. Semantic Analysis", "Front‐end", "String y = \"hello\";", "// { braces } and % percent and \\backslash", "after the code", "B2: 7: f = d + 1", "plain fancyvrb block", "int main(void) { return 0; }"],
    hides: ["\\begin{code}", "\\end{code}", "\\lecture", "[fontsize"],
  },
};

test("renders real-world document shapes without omitted blocks, errors or leaked commands", { skip: !chrome && "Chrome is not installed", timeout: 300_000 }, async () => {
  const results = await render(Object.keys(cases));
  for (const [fixture, { shows, hides }] of Object.entries(cases)) {
    const result = results[fixture];
    assert.equal(result.thrown, undefined, `${fixture}: ${result.thrown}`);
    assert.deepEqual(result.omitted, [], `${fixture} omitted a block`);
    assert.deepEqual(result.errors, [], `${fixture} has errors`);
    for (const text of shows) assert.ok(result.text.includes(text), `${fixture} should show ${JSON.stringify(text)}\n${result.text}`);
    for (const text of hides) assert.ok(!result.text.includes(text), `${fixture} should not show ${JSON.stringify(text)}\n${result.text}`);
  }
});
