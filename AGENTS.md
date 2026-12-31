# Repository Guidelines

## Project Structure

ByosReal is an English-language monorepo for a mobile photo-sharing app with a bring-your-own-server model.

- [`api/`](api/README.md) defines the public interface between mobile clients and servers. Read it before adding or
  changing client-server behavior.
- [`server/`](server/README.md) houses the reference backend and its self-hosting instructions.
- [`app/`](app/README.md) houses the mobile client and its assets. The client must let users configure the server it
  connects to.

Document externally visible changes in `api/` and update both implementations when they are affected. Keep server
implementation details out of the public interface so other implementations can conform to it.

Call out breaking API changes and app features requiring newer server capabilities in release notes.
Include the overlap period and any required operator action.

## Documentation

Edit `AGENTS.md` or `CONCEPT.md` only when the user explicitly requests changes to that file. Keep `AGENTS.md` within
500 physical lines and 120 characters per line. Both files are excluded from the project documentation budget.
`CONCEPT.md` is also exempt from the line length limit.

Keep all other checked-in, hand-maintained project documentation within a combined 2,000 physical lines and at most
120 characters per line, regardless of file format. Count blank lines toward the line limits.

As each component gains tooling, record its setup, local run, build, format, lint, and test commands in its README.
Use English for documentation, code identifiers, comments, commit messages, and pull requests.

## Development and Coding Style

Make code self-explanatory through clear names, types, and structure. Use comments only for usage examples that draw
attention to edge cases or for directives required by tooling. Keep implementation explanations and justifications
out of code comments. Follow each component's formatter and established naming patterns.

Prioritize consistency across the project. When a change needs a new concept, first update every affected part of
the project to use it. Complete the intended change after that groundwork. Finish both steps in the same task and
never defer the remaining adoption to a TODO.

Build new lists that can grow large with bounded fetching and rendering through pagination or incremental loading.

## Testing

Keep tests with the component they exercise. Focus coverage on core user flows, the public API contract, and critical
regressions. Run unit tests frequently. The full monorepo unit suite must finish within three minutes.
An optional extended suite may take up to 15 minutes. Run it sparingly for significant changes or before releases.
Do not run it on every commit. Both limits include startup and test data setup in wall-clock time.

Verify that the server conforms to the documented public contract. For changes to server selection or client-server
integration, verify the app against a configured server.

## Commits and Pull Requests

When finishing a ticket, report a recommended bump for each affected release and add a short entry with that
bump under the matching App or Server heading in `CHANGELOG.md` under Unreleased. Use Major for breaking changes,
Minor for backward-compatible features and Patch for backward-compatible fixes.

Commit completed work autonomously after the relevant checks pass. Include only changes made for the current task and
keep the user's existing changes out of those commits. Use short, imperative English commit subjects such as
`Document server configuration`.

Keep each commit small, coherent, and independently verifiable, with the project in a working state. Split larger
tasks into focused commits. When a task requires a project-wide refactor before a functional change, keep them in
separate commits and finish committing the refactor before committing the functional change.

In pull requests, summarize the changes and verification, link relevant issues, and attach screenshots for visible
app changes when helpful. For API changes, identify which parts of the contract changed.
