# Changelog

## [1.1.0](https://github.com/googleapis/mcp-toolbox-sdk-java/compare/v1.0.0...v1.1.0) (2026-12-22)


### Features

* add Spring Boot MCP Toolbox PostgreSQL example application ([#87](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/87)) ([1fc9637](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/1fc9637f33d204c823c9f74734ba61c03efcf28d))
* **demo:** update cymbal-transit to Java SDK 1.0.0 and add comprehensive tests ([#88](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/88)) ([262869c](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/262869c2eb6619da46fa4347c5bbc98c4382462c))


### Bug Fixes

* block redirects, check handshake status, drop default cookie jar ([#94](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/94)) ([12cb742](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/12cb74245f850e870adf86b7337ebe1c5ba0e67e))
* encode toolset names as a single URL path segment ([#93](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/93)) ([65b1f61](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/65b1f61dbc3534af82528a419d0e9b2a9c2139fd))
* isolate tool auth tokens, enforce auth requirements, hide auth-sourced parameters ([#95](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/95)) ([20bfdbc](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/20bfdbcbf55ce8f7a08374f7dc80a1836a1d4525))


### Miscellaneous Chores

* **main:** release 1.0.1-SNAPSHOT ([#86](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/86)) ([1f6c785](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/1f6c78590c778de4ed1ba9dac397db8f40f2e10b))

## [1.0.0](https://github.com/googleapis/mcp-toolbox-sdk-java/compare/v0.2.0...v1.0.0) (2026-09-09)


### ⚠ BREAKING CHANGES

* prune bound parameters from exposed tool definition ([#70](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/70))

### Features

* add default parameter support ([#59](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/59)) ([92a7a02](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/92a7a02576bde67f5d8a0d46ab59c4734f5234d1))
* Add HTTP credential exposure warnings ([#55](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/55)) ([1e7b2ee](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/1e7b2eef51c2c93c818d64a17a089b9289c7b83b))
* add pre & post processing hooks for tools ([#58](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/58)) ([a998703](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/a9987037114594674a978cc6ff18e99370d7331d))
* decouple client authentication with CredentialsProvider and AuthMethods ([#63](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/63)) ([3fa5621](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/3fa562135b4eb373f0700cb6ee5c395cbba14197))
* implement version selection and session tracking in java sdk ([#66](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/66)) ([fdcb675](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/fdcb675837ac58650a2ff8a6279bd9d099dadfab))
* introduce Transport layer abstraction and HttpMcpTransport ([#64](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/64)) ([5b06f65](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/5b06f65bc24728eed832302fa539d5c7fef271e1))
* prune bound parameters from exposed tool definition ([#70](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/70)) ([10985ff](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/10985ffde69d81156c4a709e610485e1660a0ffc))
* Support generic client headers map ([#56](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/56)) ([735f3a7](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/735f3a7cb894d40e981f8629a5507a4deed58a03))

## [0.2.0](https://github.com/googleapis/mcp-toolbox-sdk-java/compare/v0.1.1...v0.2.0) (2026-03-02)


### ⚠ BREAKING CHANGES

* transition Java SDK to MCP transport ([#38](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/38))

### Features

* add Cymbal Transit Spring Boot sample application ([#37](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/37)) ([45c4f48](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/45c4f48bfc696f9b07cb3a4c9e26eeb8695f1ff6))
* transition Java SDK to MCP transport ([#38](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/38)) ([e20696a](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/e20696a116fc267eeabb5c22e219a0d39ffad2ee))


### Miscellaneous Chores

* **main:** release 0.1.2-SNAPSHOT ([#32](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/32)) ([ae025d4](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/ae025d47a05fc95a356fcff90abfc1b7178b68dc))
* replace old partner teams with new ones (Wave 2) ([#34](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/34)) ([12ab167](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/12ab1678a57630b5b14eb492abf870625ec3c267))
* Revise README for MCP Toolbox setup instructions ([#36](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/36)) ([66f926a](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/66f926a367c65bcab61173bf2f0dfac575b17946))
* Revised the dependency version for the SDK to 0.1.1 ([#39](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/39)) ([fb65e26](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/fb65e26630367bd0a08881a68ed211f6f1eaee23))
* Revised the dependency version for the SDK to 0.1.1 ([#40](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/40)) ([86da889](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/86da88988a1300902cbcc536393a6b4b5f39a7f4))
* Revised the dependency version for the SDK to 0.1.1 ([#41](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/41)) ([61f7e87](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/61f7e875877c3cb2167827b1f729faa43581fc50))
* Revised the dependency version for the SDK to 0.1.1 ([#42](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/42)) ([53679dc](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/53679dcc8b4a5400b550a43324016864621e7d37))

## [0.1.1](https://github.com/googleapis/mcp-toolbox-sdk-java/compare/v0.1.0...v0.1.1) (2026-02-18)


### Miscellaneous Chores

* Add E2E test and cloudbuild config ([#9](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/9)) ([dbd66ce](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/dbd66ce27f94e32759643678cc03217339d33459))
* add project-specific metadata to `pom.xml` ([#25](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/25)) ([ee0fb62](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/ee0fb628eda80c57b716d58d919039229c2facf0))
* Add Workflows for nightly and on-merge tests ([#26](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/26)) ([3346c2c](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/3346c2cbfa29376c4f0355d55dce5b48d5db525a))
* Create tools.yaml for the sample usage project ([#27](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/27)) ([1d4c374](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/1d4c37434311c2ffc4866726983efa76024b4f31))
* disable component inclusion in release tags ([#17](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/17)) ([36fd6dd](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/36fd6dd51dd22a31f0c08baf98d91846d1fe853c))
* **main:** release 0.1.1-SNAPSHOT ([#20](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/20)) ([cb47ec4](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/cb47ec4114e7eec7dcbecb96e73d9e573f430da1))
* modify issue templates ([#3](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/3)) ([c30a6fa](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/c30a6fa5b5f57d396f4724fede1b83932e0d253b))
* Remove GCS repository from pom.xml ([#29](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/29)) ([1759fd2](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/1759fd2b09049499313891567c08b9f79c7db1b5))
* Set up test / sample files and instructions for the Java SDK ([#19](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/19)) ([6f408d6](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/6f408d6f3240fc1972971a482dd9d79b23592390))
* Update github configs ([#4](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/4)) ([dd9e466](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/dd9e46644e99a0d35bd100dcf58ea848014e3e60))


### Documentation

* fix javadoc issues and update CI to check generation ([#23](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/23)) ([5b7f215](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/5b7f215def12e98592490c681efb3e561b3fe613))

## 0.1.0 (2026-02-11)


### Features

* Add `loadToolset` method with support for parameter/auth bindings and strict validation for unknown tools. ([0c28bb8](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/0c28bb81243bb7a510297c679e8c9468fbfff3a3))
* add versions.txt for tracking and update project version ([#12](https://github.com/googleapis/mcp-toolbox-sdk-java/issues/12)) ([5737e6e](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/5737e6e3224b030c15ceb3c21617eff16db2ad53))
* **core:** Initial setup of Core SDK ([7428bf2](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/7428bf2a1104ff2d454dce5c7cdda2441e401113))


### Documentation

* Add note about Java SDK feature parity status. ([3c48030](https://github.com/googleapis/mcp-toolbox-sdk-java/commit/3c4803099843f95e5d57b53e51693841a86db6f9))

## Changelog
