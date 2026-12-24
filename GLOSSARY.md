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
