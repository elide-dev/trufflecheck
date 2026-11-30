# Changelog

## [0.2.0](https://github.com/elide-dev/trufflecheck/compare/v0.1.1...v0.2.0) (2026-11-30)


### ⚠ BREAKING CHANGES

* default behavior changed. TruffleStackfulException reports in compiled code only, TruffleSkippedException no longer lists SlowPathException and UnexpectedResultException, compiled-code rules follow calls into same-file helpers, and the shipped profile enables new rules, two of them at error level. See "Upgrading from 0.1.x" in the README for each change and the key that restores the old behavior.

### Features

* defaults follow the upstream Truffle guidelines ([a43bb33](https://github.com/elide-dev/trufflecheck/commit/a43bb331f167c13c3cf7df9748df4799ec5ddde1))
* follow calls from compiled code into same-file helpers ([d407742](https://github.com/elide-dev/trufflecheck/commit/d407742f1c219f099b523e3f98bdc9e6b61f3f7a)), closes [#13](https://github.com/elide-dev/trufflecheck/issues/13)
* language.scope, one list of language packages for scoped rules ([7dc511d](https://github.com/elide-dev/trufflecheck/commit/7dc511d198cdb23ffbb362a5315d6d18c3e90a5e))
* policy keys as -XepOpt flags, rule-name aliases, and unknown-key warnings ([1ded421](https://github.com/elide-dev/trufflecheck/commit/1ded4218484da89f8e9a820db28a2d111bc7bec9)), closes [#9](https://github.com/elide-dev/trufflecheck/issues/9)
* TruffleBuildTimeMutableStatic reports mutable statics in build-time classes ([cee13e0](https://github.com/elide-dev/trufflecheck/commit/cee13e0ba21811e539bbf1b79d1254892166aa15)), closes [#17](https://github.com/elide-dev/trufflecheck/issues/17)
* TruffleCallWithoutLocation, an opt-in suggestion to pass the calling node ([3632bce](https://github.com/elide-dev/trufflecheck/commit/3632bce692751ef6c4a0bede53bf4c3aeca803dd)), closes [#20](https://github.com/elide-dev/trufflecheck/issues/20)
* TruffleExecuteNamedHelper reports execute-named helpers in DSL nodes ([d5a5812](https://github.com/elide-dev/trufflecheck/commit/d5a58122d0ff0306924489facd81b01f4d9a4ff1))
* TruffleInlinedNodeTarget reports `this` passed to inlined helpers ([0469bd9](https://github.com/elide-dev/trufflecheck/commit/0469bd9aac9cf89c3534cd8c3e6ac20d4183d16e))
* TruffleInteropSizeNarrowing reports narrowed foreign sizes ([5777480](https://github.com/elide-dev/trufflecheck/commit/57774807a29a4b5848804512566896a2b5f5ad8c))
* TruffleMutableNodeField, an opt-in rule for non-constant node fields ([7c99fec](https://github.com/elide-dev/trufflecheck/commit/7c99feca3c5ab7375e5177a269ba5305dd8d76b8)), closes [#14](https://github.com/elide-dev/trufflecheck/issues/14)
* TrufflePeConstantQueryIgnored reports a discarded isPartialEvaluationConstant ([5036592](https://github.com/elide-dev/trufflecheck/commit/50365927df5e6cab703f624ced1bba289bcfa45b))
* TruffleRestrictedApi, policy-driven groups of restricted APIs ([2801f5e](https://github.com/elide-dev/trufflecheck/commit/2801f5e749085e40e918a4255da32e3d707dca23)), closes [#18](https://github.com/elide-dev/trufflecheck/issues/18)
* TruffleRuntimeInitConstant reports layout and VarHandle constants initialized at run time ([5fecf19](https://github.com/elide-dev/trufflecheck/commit/5fecf19aa7499026a36b5afce93752f4efb09d42)), closes [#12](https://github.com/elide-dev/trufflecheck/issues/12)
* TruffleSystemPropertyOption reports settings read from the process into statics ([109d93c](https://github.com/elide-dev/trufflecheck/commit/109d93c7107300c37a00ffe35c0c0916212a2bd9))


### Bug fixes

* add hostvalue.allow for deliberate build-time values ([aa98cde](https://github.com/elide-dev/trufflecheck/commit/aa98cdeee318b504a7ab7f7e2bf740eb94fe27e7)), closes [#9](https://github.com/elide-dev/trufflecheck/issues/9)
* classinit.native-image is a known policy key ([28f37cd](https://github.com/elide-dev/trufflecheck/commit/28f37cdb1fe7e0209623482f27d032a3dffa40b7))
* install-skill.sh says when the link needs git add -f ([8f2f0b7](https://github.com/elide-dev/trufflecheck/commit/8f2f0b7344a5d8ab4716a75e9c6330142f7dda5b)), closes [#9](https://github.com/elide-dev/trufflecheck/issues/9)
* leave constructors and metadata overrides out of compiled code ([267da80](https://github.com/elide-dev/trufflecheck/commit/267da80f47aca08256b933eff7fbc13c5f18e23f)), closes [#9](https://github.com/elide-dev/trufflecheck/issues/9)
* rule messages say what goes wrong, why it matters, and the fix ([043cf37](https://github.com/elide-dev/trufflecheck/commit/043cf37790e4bbb9634fa5526d3cd5210308a9d2)), closes [#11](https://github.com/elide-dev/trufflecheck/issues/11)
* scope TruffleStackfulException to compiled code ([684cadc](https://github.com/elide-dev/trufflecheck/commit/684cadc5af99d1b8324da943b3c2d4977351f96f))
* stop reporting SlowPathException and UnexpectedResultException as skipped exceptions ([6391adc](https://github.com/elide-dev/trufflecheck/commit/6391adca3ef196a4018c14bbc7dd88c3b4da395a))
* TruffleBytecodeSwitch skips boundaries and fully exploded loops ([ee0a099](https://github.com/elide-dev/trufflecheck/commit/ee0a099ddad92796347becc01098d18c13231b8a))
* TruffleChildrenLoop checks every loop an @ExplodeLoop method covers ([1c89c13](https://github.com/elide-dev/trufflecheck/commit/1c89c1326db7f60a569216714e8baf17fe946a03))
* TruffleCompilationFinalWrite only demands invalidation for node fields ([74a2f25](https://github.com/elide-dev/trufflecheck/commit/74a2f25bdad40a977fb87100fd4ec7e3fe1d6151))
* TruffleDeoptLoop reports per-object lazy initialization behind an invalidation ([bfa6a99](https://github.com/elide-dev/trufflecheck/commit/bfa6a990cf2c3d1f1d20eddf714eb9f0a75e2acf))
* TruffleGenericCatch accepts an earlier rethrowing RuntimeException clause ([ad87d2b](https://github.com/elide-dev/trufflecheck/commit/ad87d2b5a69259182ea2fcc5c25bd87b3de4b764)), closes [#9](https://github.com/elide-dev/trufflecheck/issues/9)
* TruffleMissingBoundary recommends the narrowest boundary ([4c0ada0](https://github.com/elide-dev/trufflecheck/commit/4c0ada0179c5f1eb220cc13ad0f3ab83fbfa800b))
* TruffleStaticContextState exempts uncached nodes from getUncached() ([f877d9f](https://github.com/elide-dev/trufflecheck/commit/f877d9f5acfc13876605550b1f97c9670524b993)), closes [#10](https://github.com/elide-dev/trufflecheck/issues/10)

## [0.1.1](https://github.com/elide-dev/trufflecheck/compare/v0.1.0...v0.1.1) (2026-11-16)


### Features

* Truffle language agent skill, installable as elide-dev@trufflecheck ([50fd788](https://github.com/elide-dev/trufflecheck/commit/50fd7882c98ffc0823f577fc53b07a68a760efcf))

## 0.1.0 (2026-11-16)


### CI

* build with setup-elide and release through Release Please ([d169645](https://github.com/elide-dev/trufflecheck/commit/d169645dd27fba0c1c6f38e9ab89f9da2534a9b6))
