# Contributing to Æsh Readline

Thanks for your interest in contributing!

## Reporting issues

Bugs and feature requests go to [GitHub Issues](https://github.com/aeshell/aesh-readline/issues).
A reproduction (code, terminal, OS, JVM version) makes fixes much faster.

## Building and testing

Prerequisites: Java 8 or higher and Maven 3.6+.

```bash
mvn clean install    # build everything
mvn test             # run the test suites
```

Notes for specific setups:

- **JDK 8–11**: the formatter plugin needs Java 17+, so disable it: `mvn clean verify -P '!format'`.
- **Native test binaries**: the `native` profile activates when `GRAALVM_HOME` is set and runs the JUnit suites as native images for `terminal-tty` and `terminal-detect`. Without `GRAALVM_HOME` exported, a plain `mvn clean verify` skips those lanes entirely — CI always runs them, so export it locally if your change touches anything native-relevant (reflection, MRJAR overlays, native-image metadata).
- **Java 22+ FFM overlays**: some classes exist twice (base `src/main/java` and `src/main/java22` overlay). Always run a `clean` build after touching either copy; incremental builds can go stale.
- **Switching JDKs**: run `clean` when you switch, for the same reason.

## Pull requests

- Keep PRs focused: one issue or one coherent slice per PR.
- Behavior changes need tests. Prefer deterministic tests (latches, barriers, fixtures) over timing or sleep-based assertions.
- Native-image metadata (`reflect-config.json`, `reachability-metadata.json`, `native-image.properties`) must ride in the same commit as the code that needs it, including entries for anything tests touch reflectively.
- New reflective or `Class.forName`-based test code must work in the closed-world native test images — gate on the `org.graalvm.nativeimage.imagecode` property if the classes may not be reachable in-image.

## Documentation

User-facing API changes should update the docs site ([aeshell.github.com](https://github.com/aeshell/aeshell.github.com)): one page per terminal feature under `content/docs/readline`, linked from the site's readline `_index` and the README feature list. Inline README sections alone leave the site stale.

## License

By contributing, you agree that your contributions are licensed under the Apache License 2.0.
