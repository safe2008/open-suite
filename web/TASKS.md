# Web App tasks

What the Web App has, and what it still lacks beside the desktop application. A task is ticked in the commit that
finishes it, with its tests. The main features of every tool come first, in this order; the rest are under
[Later](#later).

## Main features

- [x] Projects: open and save, one Open Suite at a time, autosave
- [x] Sign-in with a one-time link, and live updates in every tab
- [x] Proxy: HTTP history with filters, requests and responses
- [x] Proxy: hold requests and responses; edit, forward or drop them
- [x] Repeater: tabs, send, cancel, HTTP/1 and HTTP/2
- [x] App frame
  - [x] Menu bar, the desktop's tabs in the desktop's order, unfinished ones saying so
  - [x] Dark and light theme in the desktop's colours
  - [x] Status bar: event log, all issues, memory
- [x] Target
  - [x] Site map tree with its requests and issues
  - [x] Scope editor
- [x] Logger: all tools' traffic, filtered
- [x] Organizer: saved items, notes, send to Repeater
- [x] Dashboard
  - [x] Launching scans moved to the Core and used by both applications
  - [x] New scan: addresses, crawl or audit, preset configuration, simple login
  - [x] Task cards: pause, resume, cancel, issue counts
  - [x] Live tasks: passive crawl and live audit, on from the start
  - [x] Task details: summary, audit items, issues, event log, logger, audit log
  - [x] Issues with their evidence, and marking false positives
- [x] Decoder: chained encoding, decoding and hashing
- [x] Comparer: word and byte differences
- [x] Intruder: four attack types, simple list and number payloads, results
  - [x] Update Host header toggle, built-in payload lists, URL-encoding
  - [x] Resource pool (concurrency, delay), settings (baseline, store responses, retries, redirects)
  - [x] Grep-Match: flag responses, with a result column for each expression
- [x] Proxy: WebSocket history, intercept rules, match and replace, listeners
- [x] Repeater: send history, tab groups
- [x] Repeater: messages laid out, raw, in hex and rendered, searched, and taken apart in an Inspector
- [x] Sequencer: token analysis
- [x] Collaborator: generate addresses, poll for interactions
- [x] Locator: search the traffic
- [x] Settings: the options the tools above use
- [x] Agents: turn them on and off
- [x] Extensions: list the scripts and extensions
- [x] Discover: links to the guides

## Later

- [ ] Proxy: hold WebSocket messages, open the built-in browser
- [ ] Repeater: group send, WebSocket tabs, comparing responses, notes, custom actions, a list of the sends to jump in
- [ ] Target: site map comparison, issue definitions, scope rules made of expressions, asking whether to stop recording what is out of scope
- [ ] Logger: pause, export and clear
- [ ] Organizer: collections
- [ ] Dashboard: live crawl view, more live tasks, custom scan configurations, recorded logins, API definitions, reports
- [ ] Decoder: encryption, signed tokens, saved recipes
- [ ] Comparer: ignoring parts, comparing by meaning
- [ ] Intruder: new resource pools and pool library, grep-extract and grep-payloads, auto-pause, the other payload types, payload processing rules, saved attacks
- [ ] Sequencer: live capture, choosing which tests are run
- [ ] Locator: watches
- [ ] Settings: configuration library, hotkeys, every remaining page
- [ ] Projects: rename, save a copy, import, size
- [ ] Search over everything
- [ ] Diagnostics and browser health check

## Desktop application only

- Tabs and windows that extensions add: they are made of the desktop's own components
- Clean Open Suite from computer
- Text size: use the browser's zoom
