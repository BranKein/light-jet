import { countEntries, filterEntries, formatLocation, normalizeEntries, splitMessage } from "./toolbar.mjs";

const TABS = [
  { id: "all", label: "allLogs", empty: "noEntries" },
  { id: "error", label: "errors", empty: "noErrors" },
  { id: "warning", label: "warnings", empty: "noWarnings" },
  { id: "info", label: "info", empty: "noInfo" },
];

export function icon(name, className = "icon") {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("class", className);
  const use = document.createElementNS("http://www.w3.org/2000/svg", "use");
  use.setAttribute("href", `#i-${name}`);
  svg.append(use);
  return svg;
}

function span(className, text) {
  const node = document.createElement("span");
  node.className = className;
  node.textContent = text;
  return node;
}

function toggle(header, body) {
  const expanded = header.getAttribute("aria-expanded") !== "true";
  header.setAttribute("aria-expanded", String(expanded));
  body.hidden = !expanded;
  return expanded;
}

// The log view renders only on setLog, a tab change, or a label change; cards are plain DOM with no listeners per card.
export function createLogView(section, labels, onOpenSource) {
  const tabs = section.querySelector(".log-tabs");
  const list = section.querySelector(".log-list");
  const empty = section.querySelector(".log-empty");
  const rawCard = section.querySelector(".raw-card");
  const rawHeader = rawCard.querySelector(".log-card-header");
  const rawText = rawCard.querySelector(".raw-log");
  let entries = [];
  let raw = "";
  let counts = countEntries(entries);
  let tab = "all";

  function renderTabs() {
    tabs.replaceChildren(...TABS.map(({ id, label }) => {
      const button = document.createElement("button");
      button.type = "button";
      button.setAttribute("role", "tab");
      button.dataset.tab = id;
      button.setAttribute("aria-selected", String(id === tab));
      button.append(span("", labels[label]), span("tab-count", String(counts[id])));
      return button;
    }));
  }

  function card(entry, index) {
    const { head, rest } = splitMessage(entry.message);
    const node = document.createElement("div");
    node.className = "log-card";
    node.dataset.severity = entry.severity;
    const row = document.createElement("div");
    row.className = "log-row";
    const header = document.createElement("button");
    header.type = "button";
    header.className = "log-card-header";
    header.setAttribute("aria-expanded", "false");
    const text = span("log-text", "");
    text.append(span("log-title", head));
    const location = formatLocation(entry.file, entry.line);
    if (location) text.append(span("log-location", location));
    header.append(icon("chevron-right", "icon chevron"), text);
    row.append(header);
    if (entry.file) {
      const source = document.createElement("button");
      source.type = "button";
      source.className = "log-source";
      source.dataset.index = index;
      source.title = labels.goToSource;
      source.setAttribute("aria-label", labels.goToSource);
      source.append(icon("source"));
      row.append(source);
    }
    node.append(row);
    if (rest) {
      const body = document.createElement("pre");
      body.className = "log-body";
      body.textContent = rest;
      body.hidden = true;
      node.append(body);
    }
    return node;
  }

  function renderList() {
    const shown = filterEntries(entries, tab);
    const indexes = new Map(entries.map((entry, index) => [entry, index]));
    list.replaceChildren(...shown.map(entry => card(entry, indexes.get(entry))));
    empty.hidden = shown.length > 0;
    empty.textContent = entries.length === 0 && !raw ? labels.noLog : labels[TABS.find(({ id }) => id === tab).empty];
  }

  function render() {
    renderTabs();
    renderList();
  }

  tabs.addEventListener("click", event => {
    const button = event.target.closest("button[data-tab]");
    if (!button || button.dataset.tab === tab) return;
    tab = button.dataset.tab;
    render();
  });

  list.addEventListener("click", event => {
    const source = event.target.closest(".log-source");
    if (source) {
      const { file, line } = entries[Number(source.dataset.index)];
      onOpenSource(file, line);
      return;
    }
    const header = event.target.closest(".log-card-header");
    if (!header) return;
    const card = header.closest(".log-card");
    const body = card.querySelector(".log-body");
    // Single-line messages only unwrap the title.
    if (body) toggle(header, body);
    else header.setAttribute("aria-expanded", String(header.getAttribute("aria-expanded") !== "true"));
  });

  // Fill the raw log only while it is open, so a large log costs no layout while collapsed.
  rawHeader.addEventListener("click", () => {
    rawText.textContent = toggle(rawHeader, rawText) ? raw : "";
  });

  return {
    get counts() {
      return counts;
    },
    setLog(log) {
      entries = normalizeEntries(log?.entries);
      raw = typeof log?.raw === "string" ? log.raw : "";
      counts = countEntries(entries);
      rawCard.hidden = !raw;
      if (rawHeader.getAttribute("aria-expanded") === "true") rawText.textContent = raw;
      render();
    },
    render,
  };
}
