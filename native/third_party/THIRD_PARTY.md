# Vendored Third-Party Dependencies

All third-party dependencies in `native/third_party/` are committed directly as official single-header release assets so both host CTest and Android NDK builds are deterministic and work offline.

| Local Path | Library | Version | Source URL | Size (bytes) | SHA-256 | License |
|---|---|---|---:|---:|---|---|
| `native/third_party/nlohmann/json.hpp` | `nlohmann/json` | `v3.12.0` (2025-04-11) | `https://github.com/nlohmann/json/releases/download/v3.12.0/json.hpp` | `953436` | `aaf127c04cb31c406e5b04a63f1ae89369fccde6d8fa7cdda1ed4f32dfc5de63` | MIT (`Copyright (c) 2013-2025 Niels Lohmann`) |
| `native/third_party/doctest/doctest.h` | `doctest` | `v2.4.12` (2025-04-28) | `https://github.com/doctest/doctest/releases/download/v2.4.12/doctest.h` | `330334` | `2a31654ead2a6e5ef93086ca97659b701710c80275207b3bdb12676c012daceb` | MIT (`Copyright (c) 2016-2023 Viktor Kirilov`) |

## License Summaries

- **nlohmann/json** — MIT License: `https://raw.githubusercontent.com/nlohmann/json/v3.12.0/LICENSE.MIT`
- **doctest** — MIT License: `https://raw.githubusercontent.com/doctest/doctest/v2.4.12/LICENSE.txt`

> Note: Always verify `doctest.h` against the **release asset** URL above (its SHA-256 differs from `raw.githubusercontent.com`).
