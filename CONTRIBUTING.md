# Contributing to Better-Crucible

## Contributors

* [The-Pandimonium](https://github.com/The-Pandimonium)
* [Nonstop-98](https://github.com/Nonstop-98): the Replace tool's Delete all, and the vertical tool bar in as many columns as fit

If your pull request is merged, you are added here with what you made.

## How to contribute

1. Fork the repository, make a branch, and open a pull request against `main`.
2. Build the mod as the [README](README.md#build) says (`./sk setup`, then `./sk mod crucible-controls`). Put `work/dist/sk-crucible-controls.zip` in the game's `mods` folder and try your change in the Crucible editor.
3. In the pull request, say what it changes, how you tried it, and which build of the game you used (`pxVersion` in [`mods/crucible-controls/mod.json`](mods/crucible-controls/mod.json)).

## Keep in mind

* **Readable names:** the code uses the names in [`mappings/`](mappings/projectx-pcode.mapping), and the build turns them back into the game's own. If a class, field or method you need has no readable name yet, add one to the mapping. See [docs/mappings.md](docs/mappings.md).
* **The game's code:** the mod changes only two of the game's classes, through [`Patches.java`](mods/crucible-controls/patches/Patches.java). Everything else is new classes that extend or call the game's. Keep it that way: a feature goes in the mod's own classes, not in another patch. If a patch truly can't be avoided, list it in [docs/bytecode-changes.md](docs/bytecode-changes.md).
* **One game build:** the mod is made for one build of the game. After a game update, the mappings are updated (`./sk mappings update`, `./sk mappings check`) before anything else changes.
* **The editor only:** this is a mod for the scene editor. Don't add anything that connects to a game server.
* **Settings:** new settings go in the mod's `settings.properties` (`ModConfig`). Existing settings keep their names, so nobody loses theirs.
* **Text:** every tool has a "How it works" explanation. Update it when you change what a tool does.

## License

Contributions are under the project's license, GPL-3.0 (see [LICENSE](LICENSE)).
