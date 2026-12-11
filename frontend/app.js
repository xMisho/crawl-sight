"use strict";

const byId = (id) => document.getElementById(id);
const labels = {
  NEW: "New", STILL_PRESENT: "Still present", RESOLVED: "Resolved", UNVERIFIED: "Unverified",
};
const coverageLabels = {
  FETCHED: "Fetched", FETCH_ERROR: "Fetch error", SKIPPED_ROBOTS: "Robots skipped", UNVISITED: "Unvisited",
};
const ruleLabels = {
  NOINDEX: "Noindex directive",
  CONFLICTING_INDEXABILITY: "Conflicting indexability directives",
  MISSING_HREFLANG_SELF_REFERENCE: "Missing hreflang self-reference",
  CONFLICTING_HREFLANG: "Conflicting hreflang declarations",
  CANONICAL_TARGET_ERROR: "Canonical target returns an HTTP error",
  CANONICAL_TARGET_REDIRECT: "Canonical target redirects",
  HREFLANG_TARGET_ERROR: "Hreflang target returns an HTTP error",
  INTERNAL_LINK_REDIRECT: "Internal link points to a redirect",
  MISSING_META_DESCRIPTION: "Missing meta description",
  DUPLICATE_META_DESCRIPTION: "Duplicate meta descriptions",
  MISSING_H1: "Missing H1 heading",
  MULTIPLE_H1: "Multiple H1 headings",
  MISSING_CANONICAL: "Missing canonical tag",
  CONFLICTING_CANONICALS: "Conflicting canonical URLs",
  DUPLICATE_PAGE_TITLE: "Duplicate page titles",
  BROKEN_INTERNAL_LINK: "Broken internal link",
  HREFLANG_RECIPROCITY: "Hreflang reciprocity",
  INVALID_HREFLANG: "Invalid hreflang",
  MISSING_PAGE_TITLE: "Missing page title",
};

const recommendations = {
  NOINDEX: "Review whether the page should appear in search. Remove noindex from the applicable meta tags and response headers if it should be indexed.",
  CONFLICTING_INDEXABILITY: "Make the robots meta tag and HTTP header agree for each affected crawler.",
  MISSING_HREFLANG_SELF_REFERENCE: "Add a valid hreflang declaration for this page’s own language and URL.",
  CONFLICTING_HREFLANG: "Choose one destination per hreflang language or region code on the page.",
  CANONICAL_TARGET_ERROR: "Restore the canonical target or update the declaration to the preferred working URL.",
  CANONICAL_TARGET_REDIRECT: "Point the canonical link at the preferred final URL that returns a successful response.",
  HREFLANG_TARGET_ERROR: "Restore the alternate page or update the hreflang declaration to a working localized URL.",
  INTERNAL_LINK_REDIRECT: "Update the link to point directly to the working final URL.",
  MISSING_META_DESCRIPTION: "Add a nonblank meta description in the HTML head that summarizes the page.",
  DUPLICATE_META_DESCRIPTION: "Write a distinct meta description for each page.",
  MISSING_H1: "Add an H1 that describes the main topic of the page.",
  MULTIPLE_H1: "Review the heading structure. Where one main heading makes sense, use H2 or lower for subsections.",
  MISSING_CANONICAL: "Add a canonical link in the HTML head pointing to the preferred URL.",
  BROKEN_INTERNAL_LINK: "Update the source link to a working URL, restore the target page, or remove the link if it is obsolete.",
  CONFLICTING_CANONICALS: "Choose the preferred URL and keep a single canonical declaration pointing to it.",
  DUPLICATE_PAGE_TITLE: "Give each distinct page a title that describes its own content.",
  HREFLANG_RECIPROCITY: "Ensure the alternate page can be crawled and declares a return hreflang link to the source.",
  INVALID_HREFLANG: "Correct the language and region codes and make sure the declaration points to a valid HTTP(S) URL.",
  MISSING_PAGE_TITLE: "Add a descriptive, nonblank title element inside the page’s HTML head.",
};

const resolutionExplanations = {
  NOINDEX: "The latest crawl found no applicable noindex directive in the recorded robots tags or headers.",
  CONFLICTING_INDEXABILITY: "The latest crawl found no explicit index and noindex conflict within a crawler scope.",
  MISSING_HREFLANG_SELF_REFERENCE: "The latest crawl confirmed a self-reference or found that the hreflang declarations were removed.",
  CONFLICTING_HREFLANG: "The latest crawl found at most one destination for the affected language code.",
  CANONICAL_TARGET_ERROR: "The latest crawl confirmed that the original reference was removed or that its target now responds successfully.",
  CANONICAL_TARGET_REDIRECT: "The latest crawl confirmed that the original reference was removed or that its target now responds successfully.",
  HREFLANG_TARGET_ERROR: "The latest crawl confirmed that the original reference was removed or that its target now responds successfully.",
  INTERNAL_LINK_REDIRECT: "The latest crawl confirmed that the original reference was removed or that its target now responds successfully.",
  MISSING_META_DESCRIPTION: "The latest crawl found a nonblank meta description.",
  DUPLICATE_META_DESCRIPTION: "The latest crawl checked every previously affected page. At most one still uses the shared description.",
  MISSING_H1: "The latest crawl found an H1 heading.",
  MULTIPLE_H1: "The latest crawl found at most one H1 heading.",
  MISSING_CANONICAL: "The latest crawl found a canonical declaration in the HTML head.",
  BROKEN_INTERNAL_LINK: "The latest crawl found that the source no longer links to the target or that the target now responds successfully.",
  CONFLICTING_CANONICALS: "The latest crawl found at most one distinct valid canonical URL on the page.",
  DUPLICATE_PAGE_TITLE: "The latest crawl checked every previously affected page. At most one still uses the shared title.",
  HREFLANG_RECIPROCITY: "The latest crawl found a return hreflang link or confirmed that the source removed the original alternate declaration.",
  INVALID_HREFLANG: "The latest crawl confirmed that the original invalid declaration is gone.",
  MISSING_PAGE_TITLE: "The latest crawl found a nonblank title on the page.",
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

const unclassified = "UNCLASSIFIED";

function classificationLabel(value) {
  return value === unclassified ? "Unclassified" : value.toLowerCase().replaceAll("_", " ")
    .replace(/^./, (letter) => letter.toUpperCase()).replace(/\bseo\b/g, "SEO");
}

function findingKey(key) {
  return JSON.stringify([key.rule, key.source, key.target, key.qualifier]);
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
    for (const field of ["severity", "category"]) {
      const values = [...new Set(state.changes.map((finding) => finding[field] ?? unclassified))].sort();
      fillSelect(byId(field), "All", values.map((value) => [value, classificationLabel(value)]));
    }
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
  const findings = new Map(report.findings.map((finding) => [findingKey(finding.key), finding]));
  return {report, filename, urls, findings};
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

function findingClassification(finding) {
  if (!finding.severity && !finding.category) return null;
  const classification = element("div", undefined, "finding-classification");
  if (finding.severity) {
    const severity = element("span", classificationLabel(finding.severity), "severity");
    severity.dataset.level = finding.severity;
    severity.setAttribute("aria-label", "Severity: " + severity.textContent);
    classification.append(severity);
  }
  if (finding.category) classification.append(element("span", classificationLabel(finding.category), "muted"));
  return classification;
}

function guidanceFor(finding) {
  const rule = finding.key.rule;
  if (finding.status === "RESOLVED") {
    const explanation = Object.hasOwn(resolutionExplanations, rule)
      ? resolutionExplanations[rule] : "The latest crawl provided enough evidence to confirm resolution.";
    return ["Why this is resolved", explanation];
  }
  if (finding.status === "UNVERIFIED") {
    const detail = rule === "HREFLANG_RECIPROCITY"
      ? "Recrawl the source and alternate pages so CrawlSight can check for a return hreflang link."
      : "Recrawl the affected pages to collect enough evidence to check whether the issue is fixed.";
    return ["How to verify", detail];
  }
  return Object.hasOwn(recommendations, rule) ? ["How to fix", recommendations[rule]] : null;
}

function renderFindings() {
  const outcome = byId("outcome").value;
  const rule = byId("rule").value;
  const severity = byId("severity").value;
  const category = byId("category").value;
  const terms = byId("search").value.toLowerCase().trim().split(/\s+/).filter(Boolean);
  const visible = state.changes.filter((finding) =>
    (!outcome || finding.status === outcome) && (!rule || finding.key.rule === rule)
      && (!severity || (finding.severity ?? unclassified) === severity)
      && (!category || (finding.category ?? unclassified) === category)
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
    const classification = findingClassification(finding);
    if (classification) ruleCell.append(classification);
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
  const classification = findingClassification(finding);
  if (classification) body.append(classification);
  const duplicateDescription = key.rule === "DUPLICATE_META_DESCRIPTION";
  const duplicateText = duplicateDescription || key.rule === "DUPLICATE_PAGE_TITLE";
  if (key.qualifier && !duplicateText) body.append(element("p", "Qualifier: " + key.qualifier, "muted"));
  if (key.rule === "INVALID_HREFLANG") {
    body.append(element("p", "Declared target: " + (key.target || "(blank)"), "source"));
  }
  const advice = guidanceFor(finding);
  if (advice) {
    const [heading, explanation] = advice;
    const guidance = element("div", undefined, "recommendation");
    guidance.append(element("strong", heading), element("p", explanation));
    body.append(guidance);
  }
  const affectedUrls = new Set();
  if (duplicateText) {
    for (const entry of state.reports) {
      const urls = entry.findings.get(findingKey(key))?.evidence?.urls;
      if (Array.isArray(urls)) {
        for (const url of urls) if (typeof url === "string") affectedUrls.add(url);
      }
    }
  }
  const urls = [...affectedUrls].sort();
  if (duplicateText) {
    const group = element("p", undefined, "duplicate-group");
    group.append(element("strong", duplicateDescription ? "Shared description: " : "Shared title: "), document.createTextNode(key.qualifier));
    if (urls.length) group.append(element("span", urls.length + " affected URLs across both reports", "muted"));
    body.append(group);
  }
  const columns = element("div", undefined, "evidence-columns");
  for (const [index, entry] of state.reports.entries()) {
    const column = element("section", undefined, "evidence-column");
    column.append(element("h4", index === 0 ? "Before" : "After"));
    if (duplicateText) {
      if (!urls.length) column.append(element("p", "Affected URLs unavailable.", "muted"));
      for (const url of urls) {
        column.append(pageEvidence("Page", url, entry.urls.get(url), key));
      }
    } else {
      column.append(pageEvidence("Source", key.source, entry.urls.get(key.source), key));
      if (key.target && key.rule !== "INVALID_HREFLANG") {
        column.append(pageEvidence("Target", key.target, entry.urls.get(key.target), key));
      }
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
  const requiresSuccessfulHtml = ["CONFLICTING_CANONICALS", "DUPLICATE_PAGE_TITLE",
    "MISSING_META_DESCRIPTION", "DUPLICATE_META_DESCRIPTION", "MISSING_H1", "MULTIPLE_H1",
    "MISSING_CANONICAL"].includes(key.rule);
  if (requiresSuccessfulHtml && (observation?.state !== "FETCHED" ||
      !(observation.statusCode >= 200 && observation.statusCode < 300))) return details;
  const redirect = observation?.redirectLocation;
  if (label === "Target" && redirect) {
    details.append(element("p", "Location: " + (redirect.resolvedUrl ?? redirect.rawValue), "source"));
  }
  const html = observation?.html;
  if (requiresSuccessfulHtml && !html) details.append(element("p", "No HTML observation recorded.", "muted"));
  if (!html) return details;

  const evidence = element("ul");
  if (key.rule === "MISSING_PAGE_TITLE" && typeof html.title === "string") {
    evidence.append(element("li", "Title: " + (html.title.trim() || "(blank)")));
  }
  if (key.rule === "DUPLICATE_PAGE_TITLE") {
    const matches = html.title === key.qualifier;
    evidence.append(element("li", typeof html.title === "string"
      ? (matches ? "Shares title: " : "Title: ") + (html.title.trim() || "(blank)")
      : "Title unavailable in this report."));
  }
  if (key.rule === "CONFLICTING_CANONICALS") {
    const destinations = html.canonicalDestinations;
    if (!Array.isArray(destinations)) {
      evidence.append(element("li", "Canonical evidence unavailable in this report."));
    } else if (!destinations.length) {
      evidence.append(element("li", "No valid canonical destinations."));
    } else {
      for (const destination of destinations) evidence.append(element("li", "Canonical: " + destination));
    }
  }
  if (key.rule === "MISSING_META_DESCRIPTION" || key.rule === "DUPLICATE_META_DESCRIPTION") {
    evidence.append(element("li", typeof html.metaDescription === "string"
      ? "Meta description: " + (html.metaDescription.trim() || "(blank)")
      : "Meta description unavailable in this report."));
  }
  if (key.rule === "MISSING_H1" || key.rule === "MULTIPLE_H1") {
    if (Array.isArray(html.h1Headings)) {
      evidence.append(element("li", "H1 headings: " + html.h1Headings.length));
      for (const text of html.h1Headings) evidence.append(element("li", text || "(blank heading)"));
    } else {
      evidence.append(element("li", "H1 evidence unavailable in this report."));
    }
  }
  if (key.rule === "MISSING_CANONICAL") {
    if (Array.isArray(html.canonicalDeclarations)) {
      if (!html.canonicalDeclarations.length) evidence.append(element("li", "No canonical tag."));
      for (const declaration of html.canonicalDeclarations) {
        evidence.append(element("li", "Declared canonical: " + (declaration?.rawValue || "(blank)")));
      }
    } else {
      evidence.append(element("li", "Canonical tag evidence unavailable in this report."));
    }
  }
  if (label === "Source" && ["NOINDEX", "CONFLICTING_INDEXABILITY"].includes(key.rule)) {
    for (const [field, caption] of [["metaRobots", "Robots meta"], ["xRobotsTags", "X-Robots-Tag"]]) {
      if (!Array.isArray(html[field])) {
        evidence.append(element("li", caption + " evidence unavailable."));
      } else if (!html[field].length) {
        evidence.append(element("li", caption + ": none recorded."));
      } else {
        for (const value of html[field]) evidence.append(element("li", caption + ": " + value));
      }
    }
  }
  if (label === "Source" && ["CANONICAL_TARGET_ERROR", "CANONICAL_TARGET_REDIRECT",
    "INTERNAL_LINK_REDIRECT"].includes(key.rule)) {
    const references = key.rule === "INTERNAL_LINK_REDIRECT" ? html.internalLinks : html.canonicalDestinations;
    if (!Array.isArray(references)) {
      evidence.append(element("li", "Reference evidence unavailable."));
    } else if (key.rule !== "INTERNAL_LINK_REDIRECT") {
      if (!references.length) evidence.append(element("li", "No valid canonical destinations."));
      for (const value of references) evidence.append(element("li", "Canonical: " + value));
    } else {
      evidence.append(element("li", references.includes(key.target) ? "Linked target: " + key.target
        : "Original target not listed among the recorded links."));
    }
  }
  if (["HREFLANG_RECIPROCITY", "MISSING_HREFLANG_SELF_REFERENCE", "CONFLICTING_HREFLANG",
    "HREFLANG_TARGET_ERROR"].includes(key.rule) && Array.isArray(html.hreflang)) {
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
byId("severity").addEventListener("change", resetFilters);
byId("category").addEventListener("change", resetFilters);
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
