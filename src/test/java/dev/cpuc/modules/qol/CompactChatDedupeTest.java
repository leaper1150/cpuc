package dev.cpuc.modules.qol;

import java.time.LocalTime;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link CompactChatDeduplicator}, AutoGG trigger matching, and NameProtect text masking.
 */
class CompactChatDedupeTest {

    @Test
    void collapsesConsecutiveDuplicateMessagesWithCounter() {
        CompactChatDeduplicator dedupe = new CompactChatDeduplicator();

        CompactChatDeduplicator.DedupeResult r1 = dedupe.process("Crystal popped!");
        assertFalse(r1.duplicate());
        assertEquals(1, r1.count());
        assertEquals("", r1.suffix());

        CompactChatDeduplicator.DedupeResult r2 = dedupe.process("Crystal popped!");
        assertTrue(r2.duplicate());
        assertEquals(2, r2.count());
        assertEquals(" [x2]", r2.suffix());

        CompactChatDeduplicator.DedupeResult r3 = dedupe.process("Crystal popped!");
        assertTrue(r3.duplicate());
        assertEquals(3, r3.count());
        assertEquals(" [x3]", r3.suffix());
        assertEquals("Crystal popped! [x3]", CompactChatDeduplicator.formatCollapsed("Crystal popped!", r3.count()));
    }

    @Test
    void resetsCounterWhenDifferentMessageArrives() {
        CompactChatDeduplicator dedupe = new CompactChatDeduplicator();

        dedupe.process("gg");
        dedupe.process("gg");
        assertEquals(2, dedupe.getConsecutiveCount());

        CompactChatDeduplicator.DedupeResult different = dedupe.process("wp");
        assertFalse(different.duplicate());
        assertEquals(1, different.count());
        assertEquals("", different.suffix());

        CompactChatDeduplicator.DedupeResult ggAgain = dedupe.process("gg");
        assertFalse(ggAgain.duplicate());
        assertEquals(1, ggAgain.count());
    }

    @Test
    void normalizesColorCodesTimestampsAndExistingCounters() {
        CompactChatDeduplicator dedupe = new CompactChatDeduplicator();

        CompactChatDeduplicator.DedupeResult first = dedupe.process("[12:34] §aPlayer joined the game");
        assertFalse(first.duplicate());
        assertEquals("Player joined the game", first.normalizedKey());

        CompactChatDeduplicator.DedupeResult second = dedupe.process("§ePlayer joined the game [x5]");
        assertTrue(second.duplicate());
        assertEquals(2, second.count());
        assertEquals(" [x2]", second.suffix());
    }

    @Test
    void neverCollapsesBlankSeparatorLines() {
        CompactChatDeduplicator dedupe = new CompactChatDeduplicator();

        dedupe.process("Match Started");
        CompactChatDeduplicator.DedupeResult blank1 = dedupe.process("   ");
        CompactChatDeduplicator.DedupeResult blank2 = dedupe.process("");
        assertFalse(blank1.duplicate());
        assertFalse(blank2.duplicate());

        CompactChatDeduplicator.DedupeResult afterBlank = dedupe.process("Match Started");
        assertFalse(afterBlank.duplicate());
        assertEquals(1, afterBlank.count());
    }

    @Test
    void formatsTimestampAndMatchesMultiTermSearch() {
        assertEquals("[09:05] ", CompactChatDeduplicator.formatTimestamp(LocalTime.of(9, 5)));
        assertEquals("[23:59] ", CompactChatDeduplicator.formatTimestamp(LocalTime.of(23, 59)));

        assertTrue(CompactChatDeduplicator.matchesSearch("§b[CPUC] §fTotem popped by Steve", ""));
        assertTrue(CompactChatDeduplicator.matchesSearch("§b[CPUC] §fTotem popped by Steve", "totem steve"));
        assertTrue(CompactChatDeduplicator.matchesSearch("§b[CPUC] §fTotem popped by Steve", "POPPED"));
        assertFalse(CompactChatDeduplicator.matchesSearch("§b[CPUC] §fTotem popped by Steve", "totem alex"));
        assertFalse(CompactChatDeduplicator.matchesSearch("", "gg"));
    }

    @Test
    void matchesStandardAutoGgTriggersAndMasksUsernames() {
        assertTrue(AutoTextAutoGgModule.matchesAutoGgTrigger("§6§lVICTORY! §eYou beat the arena!"));
        assertTrue(AutoTextAutoGgModule.matchesAutoGgTrigger("You won the Crystal PvP duel!"));
        assertTrue(AutoTextAutoGgModule.matchesAutoGgTrigger("Winner: Steve"));
        assertTrue(AutoTextAutoGgModule.matchesAutoGgTrigger("Game Over - returning to lobby"));
        assertTrue(AutoTextAutoGgModule.matchesAutoGgTrigger("1st Killer - Alex (14)"));
        assertFalse(AutoTextAutoGgModule.matchesAutoGgTrigger("Player joined the lobby"));

        assertEquals(
            "CPUCPlayer popped CPUCPlayer's totem",
            NameProtectModule.maskText("YoyoPvP popped yoyopvp's totem", "YoyoPvP", "CPUCPlayer")
        );
    }
}
