# Perilous Moons: work in progress (local branch, not released)

## Order of chapters (rough size in lines: spec + Kotlin + tests)
Each chapter comes with its strict play-through, a closed-chat case and a relog case.
1. Skeleton: spec header, stages, requirements, hook_states, the three Moons' `[[kills]]`, anchor, quest list row,
   progress test (~300).
2. Ritual items (23-27): supply crates, grubby sapling, pestle on grub, bream at the stream, lizard trap and bush,
   knife on bream / lizard, the items handed to Eyatlalli (~700).
3. Gates (0-5): Attala and Zuma, the quest's Sulphur Nagua (spawn, attack refused unless stage 2, its kill), back to
   Attala, the builders (~500).
4. Cam Torum and the antechamber (5-10): Jessamine, the entrance refusals, Attala, Zuma and Jessamine at the murals
   (~350).
5. Camps (10-12): building supplies, the three camp spots, the ranges, the refusals before them (~450).
6. Talismans (12-17): Jessamine, Nahta and the blacksmith through QuestTalk with Trade kept, the infusion scene
   (~450).
7. Talisman search (17-23): one spot, Locate's direction, Eyatlalli appears, Zuma gone (~400).
8. The Moons (28-30): each kill's lines, earlier kills count, Zuma at the Eclipse Moon, the statue gate only with the
   finished quest (~400).
9. Ending (30-36): Zuma, Jessamine, Attala, Eyatlalli, rewards, post-quest talk (~300).

Sources: OSRS Wiki "Perilous Moons" and "Transcript:Perilous Moons" (988 dialogue rows through
tools/quests/transcript_to_dialogue.py), Quest Helper's stage values, the cache's npc and loc types.

## Decided (not to reopen)
- `[[kills]]` is main's key (with `share` / `wait`); no spawns.when.
- The quest's Sulphur Nagua refuses attacks unless the stage is 2.
- The talisman search is on one spot.
- Moon kills from before the quest count; the Lunar Chest is not changed.
- The statue gate only with the finished quest.
- Nahta and the blacksmith go through QuestTalk; their Trade keeps working.

## Stages (varbit pmoon_quest, complete 36; Quest Helper's values)
0 Attala/Zuma at the gates, start ("Yes.") -> 2; 2 kill the quest's Sulphur Nagua -> 4; 4 back to Attala -> 5;
5/6 into Cam Torum, Jessamine -> 7; 7 into Neypotzli -> 8; 8 Attala, Zuma, Jessamine at the murals
(pmoon_murals_inspected 1, 2) -> 10; 10 three camps (pmoon_camp_1..3) -> 12; 12-14 Jessamine, the two talismans -> 15;
15 Nahta -> 16; 16 the blacksmith -> 17; 17 the talisman search (3x3 around 1525,9580,0, Quest Helper) -> 18;
18-22 Eyatlalli, then Jessamine -> 23; 23 ritual items (scales -> 24, tail -> 25, paste -> 26) -> 27;
27 Eyatlalli -> 28; 28/29 the three Moons (pmoon_boss_*_dead) -> 30 at Jessamine; 30 Zuma -> 31; 31 Eyatlalli -> 36.

## Npc forms (cache multinpc on pmoon_quest)
- Attala / Zuma: _gates 0-4, _camtorum 5-7, _dungeon 8-31 (Zuma's has no 19-28: he is gone); the bases show all.
- Jessamine: _camtorum 0-7, _dungeon 8-36. Eyatlalli: _discovered 18-19, base 20-35, _postquest by its own var.
- pmoon_quest_nagua: only at 2 (op2 Attack). pmoon_quest_guard: 0. Builders: _plank 0-5, _noplank 8-36.
- Nahta (cam_torum_shop_magic) and the blacksmith: Talk-to + Trade; QuestTalk, Trade kept at every stage.

## Chapter 2 (ritual items): built, simplified (tell the manager)
- PmCamp.kt: the supply crates (menu + three direct ops, the Transcript's boxes), grub sapling (0.05 x Hunter),
  pestle on grub, river fishing spot with a big net (3 Fishing), knife on bream / raw lizard, the lizard rock trap
  and bush (trap varbits pmoon_lizard_trap_set_1..3; the raw lizard dropped on the trap's tile, 0.9 x Hunter up to 90).
- Left out (manager OK): the bream's net alignment; the lizard's walk to the trap. Left out because the Wiki gives
  no numbers (manager: build to the Wiki's levels/ticks if it gives them, else leave out, marked Simplified): the
  extra grub / double bream / two or three lizards, the Herblore crate's "too recently" wait. The fizzle when
  leaving comes with the teleboxes' chapter. Messages outside the Transcript are
  authored and marked.
- Eyatlalli: spawn in the quests' npcs.toml (1445,9639,1), Talk-to forwarded from the base; the spec's hand-in places
  each item at the line after its box, resumes by `from`, and the "after placing" sections cover lost items.

## Missing: hooks to build (nothing in content handles these locs yet)
- Camp ranges (pmoon_range, 3 tiles) and the building-supplies crates (pmoon_camp_supplies_1..3: as many supplies
  as camps left, plus hammer and saw); the telebox entries' refusals before the quest ("speak to the others",
  "grab the supplies", the boss entrance line).
- Talisman "Locate" (direction from the one tile), Eyatlalli's appearance, Zuma's disappearance at the Eclipse Moon.
- The nagua: spawned at 1453,3129,0 (Quest Helper), attack refused unless stage 2 at every way in (op2, spell,
  ranged); [[kills]] for 2 -> 4.
- The Moons: earlier kills count (the collection log's, as the Lunar Chest reads them, or a dead flag); the statues
  open from the stage that sends the player to the Moons, as one separate spec line, live only with the finished quest.
