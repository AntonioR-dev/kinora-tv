# Kinora — instructions for Claude

## Model roles (decided by the project owner on 3 Dec 2026)

- **Opus plans and reviews, always**: every work plan (phases, non-trivial fixes) and every review of written code goes to an agent running the Opus model.
- **Sonnet writes the code**: implementation is done by agents running the Sonnet model (or by the main session, if it is Sonnet).
- The coordinator (the main session) splits the tasks, verifies builds and tests, tries the app on the stick, and reports to the project owner.
