package dev.vy.drt.tracking;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WheelOfFateEvidenceTest {
	@Test
	void requiresConsumptionInsteadOfAvailabilityOrHistoricalState() {
		assertTrue(WheelOfFateEvidence.confirmedUse("YOU USED A WHEEL OF FATE!"));
		assertTrue(WheelOfFateEvidence.confirmedUse("WHEEL OF FATE USED"));
		assertTrue(WheelOfFateEvidence.confirmedUse("REROLLED YOUR CHEST WITH A WHEEL OF FATE!"));
		assertFalse(WheelOfFateEvidence.confirmedUse("WHEEL OF FATE ACTIVE"));
		assertFalse(WheelOfFateEvidence.confirmedUse("A WHEEL OF FATE CAN BE USED TO REROLL"));
		assertFalse(WheelOfFateEvidence.confirmedUse("YOU ALREADY REROLLED WITH A WHEEL OF FATE"));
		assertFalse(WheelOfFateEvidence.confirmedUse("WHEEL OF FATE USED TO REROLL CHESTS"));
	}
}
