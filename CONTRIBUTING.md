# Contributing to Better-Crucible

## Contributors

* [The-Pandimonium](https://github.com/The-Pandimonium): the mod itself
* [Nonstop-98](https://github.com/Nonstop-98):
  * **Gizmo:** handles on the selection in the Select and Region tools, to move, turn and resize it ([#10](https://github.com/The-Pandimonium/Better-Crucible/pull/10))
  * **Selecting:** Shift and Ctrl to select several things in the Region and Select tools ([#11](https://github.com/The-Pandimonium/Better-Crucible/pull/11))
  * **Replace tool:** Delete all ([#1](https://github.com/The-Pandimonium/Better-Crucible/pull/1))
  * **Tool bar:** the vertical tool bar in as many columns as fit ([#1](https://github.com/The-Pandimonium/Better-Crucible/pull/1)), and an arrow to hide and show it ([#15](https://github.com/The-Pandimonium/Better-Crucible/pull/15))
  * **Tools window:** drag tools to reorder them ([#13](https://github.com/The-Pandimonium/Better-Crucible/pull/13))
  * **Layers:**
    * Move Up / Move Down buttons, and drag to reorder, with Undo ([#4](https://github.com/The-Pandimonium/Better-Crucible/pull/4))
    * a clearer visibility symbol that shows or hides all layers with a click ([#5](https://github.com/The-Pandimonium/Better-Crucible/pull/5))
    * the order of its columns is saved ([#6](https://github.com/The-Pandimonium/Better-Crucible/pull/6))
    * hidden layers are dimmed ([#7](https://github.com/The-Pandimonium/Better-Crucible/pull/7))
    * drag over check boxes to toggle them, in the Layers list and the Tools window ([#13](https://github.com/The-Pandimonium/Better-Crucible/pull/13))
  * **Number boxes:** a drag on the arrows is one step of Undo ([#14](https://github.com/The-Pandimonium/Better-Crucible/pull/14))
  * **View:** Hide Config Words ([#3](https://github.com/The-Pandimonium/Better-Crucible/pull/3))
  * **Themes:** speed-ups and fixes ([#8](https://github.com/The-Pandimonium/Better-Crucible/pull/8)), and more theme and UI fixes, including the Color Code box in every colour tab ([#12](https://github.com/The-Pandimonium/Better-Crucible/pull/12))
  * **Marks:** the "Discard changes?" prompt no longer appears on maps with Marks ([#9](https://github.com/The-Pandimonium/Better-Crucible/pull/9))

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
