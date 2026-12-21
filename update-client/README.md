# Shared Vyriv updater

The source and build definition in BetterPV and DRT are synchronized copies of one updater library. The existing JVM property election selects the coordinator. The helper is packaged inside the shared library and uses Minecraft's Java runtime.

## Signing

VyAPI requires a base64 PKCS#8 Ed25519 private key in the secret environment variable VYRIV_UPDATE_SIGNING_KEY. The corresponding base64 X.509 DER public key must be supplied as VYRIV_UPDATE_PUBLIC_KEY when building both mods. Keep the private key in secret storage, never in source, release assets, client JARs or logs. Publish only approved stable release assets with GitHub SHA-256 digests. The API signs bounded cached metadata obtained from the two fixed official repositories. The client validates the signature, release identity, checksum and actual Fabric dependencies. With no bundled key automatic update discovery is disabled and the old notice remains available.

For rotation, distribute a compatible client containing the replacement public key through the existing trusted release process before switching the API secret. The current implementation supports one trusted key, so clients with the previous key require a manual update during rotation. Do not replace a compromised key using a manifest signed only by that key.

## Installation

After consent the coordinator stages selected verified JARs in the instance config/vyriv-updater/install-* directory and extracts the worker. It writes a plan, starts Java and waits for the worker acknowledgement. The worker checks the original JVM start time, waits for exit (maximum 48 hours), backs up the original JAR and atomically replaces its contents using a verified sibling temporary file. Original filenames are retained to avoid missing or duplicate mod IDs during interruption. Backups and results stay outside mods. Filesystems without atomic replacement, changed artifacts, duplicate IDs and detected managed installations fail safely. An immediate launcher relaunch can still race the worker. Wait for the helper to finish before restarting.

A successful post-update notice requires the actual loaded version and hash to match the signed plan; a downloaded artifact alone is insufficient. A new startup can identify a completed atomic move even if the worker died before recording its result.

## Validation limits

The default local build contains no production public key. Automated tests generate their own ephemeral key and use isolated temporary JARs. Live end-to-end UI and launcher tests require a separately configured trusted signing environment and an officially published newer compatible artifact. No production key or configuration is created by the build. Managed launcher detection is conservative and incomplete; use the launcher or the official download page when ownership is uncertain.
