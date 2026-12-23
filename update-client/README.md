# Shared updater

BetterPV and DRT share the same updater. If you have both mods installed, only one handles updates.

## How updates work

The mods check my API for new releases from their official GitHub repositories. Updates are digitally signed and checked for authenticity, file integrity and Minecraft compatibility before installation.

Nothing is installed automatically. You choose whether to download and install an update.

Once approved, the updater uses Minecraft's existing Java installation to run a small, bundled installation helper. This allows it to replace the mod JAR after Minecraft closes, since files can be locked while the game is running.

The helper backs up the original JAR before replacing it. If something goes wrong, it fails safely and keeps the existing installation intact.

The updater also uses file locks to avoid replacing mods while another supported Minecraft instance is running. Older versions do not support these locks, so please wait for the installation to finish before reopening the game.

An update is only reported as successful once the correct version is loaded.

## Signing and security

The production public key is bundled with both mods. The private signing key is stored securely on my API and is never included in the mods or their source code.

The updater will not accept unsigned updates, invalid signatures or files that do not match the expected checksum.

If the signing key ever needs to be replaced, users may need to manually download a newer version containing the replacement public key.

## Compatibility

Both mods currently use version 1.1.1 of the shared updater.

If you have an older version with a broken updater, manually updating either mod may allow you to update the other normally.

If your launcher manages mod installations, use its built-in update system instead when appropriate.

## Testing

The updater has automated tests covering signature verification, file integrity, installation safety and failure recovery.

Full in-game testing requires a trusted signing environment and a newer compatible release.
