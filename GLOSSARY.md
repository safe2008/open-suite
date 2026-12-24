# Open Suite

Open Suite tests the security of web applications by sitting between a browser and the application under test. It is one product with two front ends.

## Language

**Core**:
The part of Open Suite that both front ends share: the proxy, traffic, scope, issues and scan control.
_Avoid_: Engine, backend

**Scan Engine**:
The ZAP engine that Open Suite drives to crawl and audit a target.
_Avoid_: Core, scanner

**Desktop App**:
The front end that runs in its own windows on the user's computer.
_Avoid_: Swing app, main app, legacy app

**Web App**:
The front end that a user opens in their browser, running on that same user's computer.
_Avoid_: Web UI, dashboard, SaaS

**Target**:
A web application being tested with Open Suite.
_Avoid_: Web app, site

**Tool**:
One of the tabs of Open Suite, such as Proxy or Repeater, in either front end.
_Avoid_: Module, page, feature

**Task**:
Work Open Suite does by itself and lists on the Dashboard: a Scan or a Live Task.
_Avoid_: Job, process

**Scan**:
A Task that crawls or audits chosen addresses and ends.
_Avoid_: Spider, attack

**Live Task**:
A Task that looks at the Proxy's traffic as it passes, for as long as it is capturing.
_Avoid_: Passive scan, background scan

**Issue**:
A weakness found in a Target, with the evidence for it.
_Avoid_: Finding, alert, vulnerability
