"use strict";

const byId = (id) => document.getElementById(id);
const labels = {
  NEW: "New", STILL_PRESENT: "Still present", RESOLVED: "Resolved", UNVERIFIED: "Unverified",
};
const coverageLabels = {
  FETCHED: "Fetched", FETCH_ERROR: "Fetch error", SKIPPED_ROBOTS: "Robots skipped", UNVISITED: "Unvisited",
};
const ruleLabels = {
  BROKEN_INTERNAL_LINK: "Broken internal link",
  HREFLANG_RECIPROCITY: "Hreflang reciprocity",
  INVALID_HREFLANG: "Invalid hreflang",
  MISSING_PAGE_TITLE: "Missing page title",
};

const state = {
  changes: [], reports: [], page: 0, selected: null, activeRequest: null,
};
const pageSize = 25;
const maxRequestBytes = 32 * 1024 * 1024;
const timestampFormat = new Intl.DateTimeFormat(undefined, {
  year: "numeric", month: "short", day: "numeric", hour: "numeric",
  minute: "2-digit", second: "2-digit", timeZoneName: "short",
});

function element(tag, content, style) {
  const node = document.createElement(tag);
  if (content !== undefined) node.textContent = content;
  if (style) node.className = style;
  return node;
}

function statusBadge(outcome) {
  return element("span", labels[outcome] ?? outcome, "badge " + outcome.toLowerCase());
}

function findingCount(count) {
  return count.toLocaleString() + (count === 1 ? " finding" : " findings");
}

function ruleLabel(rule) {
  return ruleLabels[rule] ?? rule;
}

function setStatus(message, error = false) {
  const status = byId("form-status");
  status.textContent = message;
  status.classList.toggle("error", error);
}

function fillSelect(select, prompt, choices) {
  select.replaceChildren(new Option(prompt, ""));
  for (const [value, label] of choices) {
    select.add(new Option(label, value));
  }
}

async function readReport(file) {
  try {
    return JSON.parse(await file.text());
  } catch {
    throw new Error(file.name + " could not be read as JSON.");
  }
}

byId("report-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  const beforeFile = byId("before").files[0];
  const afterFile = byId("after").files[0];
  if (!beforeFile || !afterFile) {
    setStatus("Choose both a before and an after report.", true);
    return;
  }
  if (beforeFile.size + afterFile.size > maxRequestBytes) {
    setStatus("Choose reports smaller than 32 MiB combined.", true);
    return;
  }

  state.activeRequest?.abort();
  const request = new AbortController();
  state.activeRequest = request;
  byId("compare").disabled = true;
  setStatus("Comparing reports…");
  try {
    const [before, after] = await Promise.all([readReport(beforeFile), readReport(afterFile)]);
    const response = await fetch("/compare", {
      method: "POST", headers: {"Content-Type": "application/json"},
      body: JSON.stringify({before, after}), signal: request.signal,
    });
    const payload = await response.json();
    if (!response.ok) throw new Error(payload.error ?? "Could not compare the reports.");
    state.changes = payload.changes;
    showOriginWarning(payload.originMismatch);
    state.reports = [indexReport(before, beforeFile.name), indexReport(after, afterFile.name)];
    state.page = 0;
    state.selected = null;
    byId("search").value = "";
    fillSelect(byId("outcome"), "All outcomes", Object.entries(labels));
    const rules = [...new Set(state.changes.map((finding) => finding.key.rule))].sort();
    fillSelect(byId("rule"), "All rules", rules.map((rule) => [rule, ruleLabel(rule)]));
    byId("result-total").textContent = findingCount(state.changes.length);
    renderSummary();
    renderCoverage();
    renderFindings();
    byId("placeholder").hidden = true;
    byId("results").hidden = false;
    setStatus("Compared " + beforeFile.name + " and " + afterFile.name + ".");
  } catch (error) {
    if (!request.signal.aborted) {
      setStatus(error.message || "Could not compare the reports.", true);
    }
  } finally {
    if (state.activeRequest === request) {
      state.activeRequest = null;
      byId("compare").disabled = false;
    }
  }
});

for (const input of [byId("before"), byId("after")]) {
  input.addEventListener("change", () => {
    state.activeRequest?.abort();
    state.activeRequest = null;
    byId("compare").disabled = false;
    byId("results").hidden = true;
    byId("placeholder").hidden = false;
    setStatus("Choose Compare reports to run the comparison.");
  });
}

function showOriginWarning(mismatch) {
  const warning = byId("origin-warning");
  warning.hidden = !mismatch;
  if (mismatch) {
    warning.replaceChildren(element("strong", "These reports start on different origins. "),
      element("span", "Before: " + mismatch.before + " · After: " + mismatch.after));
  } else {
    warning.replaceChildren();
  }
}

function indexReport(report, filename) {
  const coverage = report.coverage;
  const urls = new Map();
  for (const record of coverage.urls) {
    urls.set(record.url, record);
  }
  return {report, filename, urls};
}

function renderSummary() {
  const selected = byId("outcome").value;
  const counts = Object.fromEntries(Object.keys(labels).map((status) => [status, 0]));
  for (const finding of state.changes) counts[finding.status]++;
  const summary = byId("summary");
  summary.replaceChildren();
  for (const [status, label] of Object.entries(labels)) {
    const card = element("button", undefined, "metric");
    card.type = "button";
    card.dataset.outcome = status;
    card.setAttribute("aria-pressed", String(status === selected));
    card.setAttribute("aria-label", "Filter " + label + ", " + findingCount(counts[status]));
    card.append(statusBadge(status), element("strong", counts[status].toLocaleString()));
    card.addEventListener("click", () => {
      byId("outcome").value = selected === status ? "" : status;
      resetFilters();
      summary.querySelector('[data-outcome="' + status + '"]')?.focus();
    });
    summary.append(card);
  }
}

function renderCoverage() {
  const container = byId("coverage");
  container.replaceChildren();
  for (const [index, entry] of state.reports.entries()) {
    const {coverage, configuration} = entry.report;
    const card = element("article", undefined, "panel coverage-card");
    card.append(element("h3", (index === 0 ? "Before" : "After") + " · " + entry.filename));
    if (entry.report.startUrl) card.append(element("p", entry.report.startUrl, "source"));
    const timing = reportTiming(entry.report);
    if (timing.childElementCount) card.append(timing);
    if (configuration?.maxPages !== undefined) {
      card.append(element("p", "Page limit: " + configuration.maxPages, "muted"));
    }
    const counts = Object.fromEntries(Object.keys(coverageLabels).map((status) => [status, 0]));
    for (const item of entry.urls.values()) {
      if (Object.hasOwn(counts, item.state)) counts[item.state]++;
    }
    const list = element("dl");
    for (const [status, label] of Object.entries(coverageLabels)) {
      const item = element("div");
      item.append(element("dt", label), element("dd", counts[status].toLocaleString()));
      list.append(item);
    }
    card.append(list);
    if (coverage.discoveryTruncated || coverage.queueTruncated) {
      card.append(element("p", "Discovery was truncated by crawl limits.", "coverage-note"));
    }
    if (coverage.robotsError) {
      card.append(element("p", "Robots policy error: " + coverage.robotsError, "coverage-note"));
    }
    container.append(card);
  }
}

function reportTiming(report) {
  const container = element("div", undefined, "report-timing");
  const startedAt = typeof report.startedAt === "string" ? Date.parse(report.startedAt) : NaN;
  const finishedAt = typeof report.finishedAt === "string" ? Date.parse(report.finishedAt) : NaN;
  if (Number.isFinite(startedAt)) {
    const started = element("time", timestampFormat.format(startedAt));
    started.dateTime = report.startedAt;
    const line = element("p", "Started: ", "muted");
    line.append(started);
    container.append(line);
  }
  if (Number.isFinite(finishedAt)) {
    const finished = element("time", timestampFormat.format(finishedAt));
    finished.dateTime = report.finishedAt;
    const line = element("p", "Finished: ", "muted");
    line.append(finished);
    container.append(line);
  }
  if (Number.isFinite(startedAt) && Number.isFinite(finishedAt) && finishedAt >= startedAt) {
    const seconds = (finishedAt - startedAt) / 1000;
    const duration = new Intl.NumberFormat(undefined, {maximumFractionDigits: 3}).format(seconds);
    container.append(element("p", "Duration: " + duration + " s", "muted"));
  }
  return container;
}

function matchesSearch(finding, terms) {
  if (!terms.length) return true;
  const {key, message, status} = finding;
  const text = [key.source, key.target, key.qualifier, key.rule, ruleLabel(key.rule), message, labels[status]]
    .join(" ").toLowerCase();
  return terms.every((term) => text.includes(term));
}

function renderFindings() {
  const outcome = byId("outcome").value;
  const rule = byId("rule").value;
  const terms = byId("search").value.toLowerCase().trim().split(/\s+/).filter(Boolean);
  const visible = state.changes.filter((finding) =>
    (!outcome || finding.status === outcome) && (!rule || finding.key.rule === rule)
      && matchesSearch(finding, terms));
  const pages = Math.max(1, Math.ceil(visible.length / pageSize));
  const start = state.page * pageSize;
  const current = visible.slice(start, start + pageSize);
  if (!current.includes(state.selected)) state.selected = current[0] ?? null;
  const rows = byId("finding-rows");
  rows.replaceChildren();
  for (const finding of current) {
    const row = element("tr");
    if (state.selected === finding) row.classList.add("selected");
    const badgeCell = element("td");
    badgeCell.append(statusBadge(finding.status));
    const ruleCell = element("td");
    const button = element("button", ruleLabel(finding.key.rule), "finding-button");
    button.type = "button";
    button.setAttribute("aria-controls", "evidence");
    button.setAttribute("aria-pressed", String(state.selected === finding));
    button.addEventListener("click", () => {
      state.selected = finding;
      const previous = rows.querySelector(".selected");
      previous?.querySelector("button")?.setAttribute("aria-pressed", "false");
      previous?.classList.remove("selected");
      row.classList.add("selected");
      button.setAttribute("aria-pressed", "true");
      showEvidence(finding);
      if (window.matchMedia("(max-width: 850px)").matches) {
        byId("evidence").scrollIntoView({block: "start"});
      }
    });
    ruleCell.append(button, element("span", finding.key.source, "source"));
    row.append(badgeCell, ruleCell);
    rows.append(row);
  }
  const empty = byId("empty-findings");
  empty.hidden = current.length > 0;
  empty.textContent = state.changes.length ? "No findings match these filters." : "No findings in either report.";
  byId("findings-table").hidden = !current.length;
  byId("pagination").hidden = pages === 1;
  byId("previous").disabled = state.page === 0;
  byId("next").disabled = state.page + 1 === pages;
  byId("page-status").textContent = visible.length
    ? (start + 1) + "–" + (start + current.length) + " of " + visible.length
    : "0 findings";
  showEvidence(state.selected);
}

function showEvidence(finding) {
  const body = byId("evidence-body");
  body.replaceChildren();
  if (!finding) {
    body.append(element("p", "Select a finding to see what each crawl observed.", "muted"));
    return;
  }
  const {key} = finding;
  body.append(statusBadge(finding.status), element("p", finding.message, "description"));
  if (key.qualifier) body.append(element("p", "Qualifier: " + key.qualifier, "muted"));
  if (key.rule === "INVALID_HREFLANG") {
    body.append(element("p", "Declared target: " + (key.target || "(blank)"), "source"));
  }
  const columns = element("div", undefined, "evidence-columns");
  for (const [index, entry] of state.reports.entries()) {
    const column = element("section", undefined, "evidence-column");
    column.append(element("h4", index === 0 ? "Before" : "After"));
    column.append(pageEvidence("Source", key.source, entry.urls.get(key.source), key));
    if (key.target && key.rule !== "INVALID_HREFLANG") {
      column.append(pageEvidence("Target", key.target, entry.urls.get(key.target), key));
    }
    columns.append(column);
  }
  body.append(columns);
}

function pageEvidence(label, url, observation, key) {
  const details = element("details");
  details.open = true;
  const status = observation ? coverageLabels[observation.state] ?? observation.state : "Outside this report";
  const code = observation?.statusCode ? " · HTTP " + observation.statusCode : "";
  details.append(element("summary", label + " · " + status + code), element("code", url, "address"));
  if (observation?.fetchError) details.append(element("p", observation.fetchError, "muted"));
  const html = observation?.html;
  if (!html) return details;

  const evidence = element("ul");
  if (key.rule === "MISSING_PAGE_TITLE" && typeof html.title === "string") {
    evidence.append(element("li", "Title: " + (html.title.trim() || "(blank)")));
  }
  if (key.rule === "HREFLANG_RECIPROCITY" && Array.isArray(html.hreflang)) {
    if (!html.hreflang.length) evidence.append(element("li", "No hreflang declarations recorded."));
    for (const entry of html.hreflang) {
      evidence.append(element("li", entry.language + " → " + entry.target));
    }
  }
  if (key.rule === "INVALID_HREFLANG" && Array.isArray(html.invalidHreflang) && label === "Source") {
    const original = html.invalidHreflang.find((entry) => entry.language === key.qualifier && entry.href === key.target);
    evidence.append(element("li", original ? original.reason : "Original invalid declaration absent."));
  }
  if (key.rule === "BROKEN_INTERNAL_LINK" && Array.isArray(html.internalLinks) && label === "Source") {
    evidence.append(element("li", "Recorded internal links: " + html.internalLinks.length));
    if (html.internalLinks.includes(key.target)) {
      evidence.append(element("li", "Linked target: " + key.target));
    }
  }
  if (evidence.childElementCount) details.append(evidence);
  return details;
}

function resetFilters() {
  state.page = 0;
  state.selected = null;
  renderSummary();
  renderFindings();
}

byId("search").addEventListener("input", () => {
  state.page = 0;
  renderFindings();
});
byId("outcome").addEventListener("change", resetFilters);
byId("rule").addEventListener("change", resetFilters);
byId("previous").addEventListener("click", () => {
  state.page--;
  state.selected = null;
  renderFindings();
});
byId("next").addEventListener("click", () => {
  state.page++;
  state.selected = null;
  renderFindings();
});
