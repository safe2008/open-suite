# The Web App shares the Core with the Desktop App

Open Suite gets a second front end, the Web App, which runs on the user's own computer and is used from their browser. We build it on the existing Java Core, beside the Desktop App and in the same repository, because the proxy, project storage and scan control are the hard parts and already work. Logic that is tangled into the Desktop App's windows moves into the Core one tool at a time, in small changes that can be reviewed separately and that keep the Desktop App working.

## Considered Options

- **Rewrite in a web stack**: rejected, because it would mean rebuilding the proxy, storage and scan control before the Web App could do anything useful.
- **Replace the Desktop App**: rejected, because the Web App starts with only some of the tools.
- **Serve the Web App from inside the running Desktop App**: rejected, because the Web App should run without a desktop window.

## Consequences

- Both front ends can reach the same project file, so opening a project must take a lock and refuse a second opener.
- The Web App has its own internal API. The public REST API keeps refusing requests that come from web pages.
