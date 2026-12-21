# Shared Vyriv updater

The source and build definition in BetterPV and DRT are synchronized copies of one updater library. The existing JVM property election selects the coordinator. The helper is packaged inside the shared library and uses Minecraft's Java runtime.

## Signing

VyAPI requires a base64 PKCS#8 Ed25519 private key in the secret environment variable VYRIV_UPDATE_SIGNING_KEY. The corresponding base64 X.509 DER public key must be supplied as VYRIV_UPDATE_PUBLIC_KEY when building both mods. Keep the private key in secret storage, never in source, release assets, client JARs or logs. Publish only approved stable release assets with GitHub SHA-256 digests. The API signs bounded cached metadata obtained from the two fixed official repositories. The client validates the signature, release identity, checksum and actual Fabric dependencies. With no bundled key automatic update discovery is disabled and the old notice remains available.

For rotation, distribute a compatible client containing the replacement public key through the existing trusted release process before switching the API secret. The current implementation supports one trusted key, so clients with the previous key require a manual update during rotation. Do not replace a compromised key using a manifest signed only by that key.

## Installation

After consent the coordinator stages selected verified JARs in the instance config/vyriv-updater/install-* directory and extracts the worker. Minecraft holds an exclusive lock in its unique staging directory for its entire process lifetime. The worker validates the plan and checks the PID and creation time where available. It requires the staging lock to be held before acknowledging readiness and waits for Minecraft to accept the acknowledgement and release the lock (maximum 48 hours). An OS-released lock also covers unexpected JVM termination and is independent of PID reuse or optional process metadata.

Updated clients hold a shared instance lock from Fabric pre-launch until JVM exit. The worker retains the existing installation lock and requires an exclusive instance lock before replacing any JAR. If another cooperating Minecraft session is still running, installation fails safely. When the worker starts installing, pre-launch refuses a new updated game session until the worker finishes. Fabric pre-launch occurs after initial mod discovery, and older clients cannot participate in this lock, so an immediate relaunch of an older client remains a race. Wait for the helper to finish before restarting.

The worker backs up each original JAR and atomically replaces its contents using a verified sibling temporary file. Original filenames are retained to avoid missing or duplicate mod IDs during interruption. Backups and results stay outside mods. Filesystems without reliable file locking or atomic replacement, changed artifacts, duplicate IDs and detected managed installations fail safely. The per-installation helper log records exceptions and installation results.

The shared library version is 1.1.1. A fixed BetterPV or DRT pre-launch entrypoint takes priority over an older updater reservation. If both installed mods use the affected updater, manually install a fixed mod first. Open the fixed mod's screen to update the other mod through the usual signed flow. A new coordinator class name prevents an older mod JAR from shadowing the fixed code.

A successful post-update notice requires the actual loaded version and hash to match the signed plan; a downloaded artifact alone is insufficient. A new startup can identify a completed atomic move even if the worker died before recording its result.

## Validation limits

The default local build contains no production public key. Automated tests generate their own ephemeral key and use isolated temporary JARs. Live end-to-end UI and launcher tests require a separately configured trusted signing environment and an officially published newer compatible artifact. No production key or configuration is created by the build. Managed launcher detection is conservative and incomplete; use the launcher or the official download page when ownership is uncertain.
