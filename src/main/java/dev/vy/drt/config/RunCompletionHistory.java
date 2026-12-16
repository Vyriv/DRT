package dev.vy.drt.config;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

final class RunCompletionHistory {
	private RunCompletionHistory() {}

	private record CompletionOccurrence(String owner, String floor, long timestamp, String id) {}

	private static CompletionOccurrence occurrence(DungeonRunCompletionRecord run, String id) {
		return new CompletionOccurrence(run.playerUuid, run.floor, run.completedAtEpochMillis, id);
	}

	static boolean normalize(DrtConfig loaded) {
		if (loaded.runCompletions == null) {
			loaded.runCompletions = new ArrayList<>();
			return true;
		}
		boolean changed = false;
		Map<CompletionOccurrence, DungeonRunCompletionRecord> byId = new HashMap<>();
		for (int i = loaded.runCompletions.size() - 1; i >= 0; i--) {
			DungeonRunCompletionRecord record = loaded.runCompletions.get(i);
			if (record == null) {
				loaded.runCompletions.remove(i);
				changed = true;
				continue;
			}
			String beforeId = record.completionId;
			String beforeFingerprint = record.completionFingerprint;
			record.normalize();
			if (record.completionFingerprint.isBlank()) {
				record.completionFingerprint = fingerprint(record);
			}
			if (record.completionId.isBlank()) {
				record.completionId = "completion-" + UUID.randomUUID();
			}
			if (record.debugImported) continue;
			DungeonRunCompletionRecord kept = beforeId == null || beforeId.isBlank() ? null
				: byId.putIfAbsent(occurrence(record, beforeId), record);
			if (kept != null) {
				mergeCompletion(kept, record);
				loaded.runCompletions.remove(i);
				changed = true;
				continue;
			}
			if (!Objects.equals(beforeId, record.completionId) || !Objects.equals(beforeFingerprint, record.completionFingerprint)) {
				changed = true;
			}
		}
		return changed;
	}

	private static void mergeCompletion(DungeonRunCompletionRecord kept, DungeonRunCompletionRecord incoming) {
		if (kept == null || incoming == null) return;
		kept.manual = ManualRecord.merge(kept.manual, incoming.manual);
		if ((kept.playerUuid == null || kept.playerUuid.isBlank()) && incoming.playerUuid != null) kept.playerUuid = incoming.playerUuid;
		if (!kept.hasRecordedScore() && incoming.hasRecordedScore()) {
			kept.score = incoming.score;
			kept.scoreRecorded = incoming.scoreRecorded;
		}
		if (incoming.runTimeEvidenceRank() > kept.runTimeEvidenceRank()) {
			kept.runTimeMs = incoming.runTimeMs;
			kept.runTimeSource = incoming.runTimeSource;
			kept.runTimeEvidence = incoming.runTimeEvidence;
		}
		kept.partyMembers = PartyMemberReconciler.reconcile(kept.partyMembers, incoming.partyMembers).members();
		if (kept.chestOffers == null) kept.chestOffers = new ArrayList<>();
		if (incoming.chestOffers == null) return;
		for (DungeonChestOffer offer : incoming.chestOffers) {
			if (offer == null) continue;
			DungeonChestOffer existing = null;
			for (DungeonChestOffer candidate : kept.chestOffers) {
				if (candidate != null && candidate.chestTitle.equalsIgnoreCase(offer.chestTitle)) {
					existing = candidate;
					break;
				}
			}
			if (existing == null) {
				kept.chestOffers.add(offer.copy());
			} else {
				existing.purchased |= offer.purchased;
				if ((existing.lootEntries == null || existing.lootEntries.isEmpty()) && offer.lootEntries != null && !offer.lootEntries.isEmpty()) {
					int index = kept.chestOffers.indexOf(existing);
					DungeonChestOffer replacement = offer.copy();
					replacement.purchased |= existing.purchased;
					kept.chestOffers.set(index, replacement);
				}
			}
		}
	}

	static String fingerprint(DungeonRunCompletionRecord record) {
		if (record == null) return "";
		String payload = normalizedText(record.runSessionId) + '|'
			+ record.completedAtEpochMillis + '|'
			+ normalizedText(record.mode) + '|'
			+ normalizedText(record.floor) + '|'
			+ normalizedText(record.grade) + '|'
			+ Math.max(0L, record.runTimeMs);
		return UUID.nameUUIDFromBytes(payload.getBytes(StandardCharsets.UTF_8)).toString();
	}

	private static String normalizedText(String value) {
		return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
	}
}
