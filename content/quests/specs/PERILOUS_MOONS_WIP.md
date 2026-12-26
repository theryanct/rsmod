# Perilous Moons: work in progress (parked, no spec yet)

Sources: OSRS Wiki "Perilous Moons" and "Transcript:Perilous Moons" (988 dialogue rows through
tools/quests/transcript_to_dialogue.py), Quest Helper's stage values, the cache's npc and loc types.

## Built on this branch
- `[[kills]]` (QuestSpec.Kill, QuestSpecRunner): on NpcKilledEvent for the hero only (nobody else who hit it), when
  `when` holds, var actions at once (set_state only forward, set_flag, clear_flag, set_var, add_var), then `section` /
  `mes` in a dialogue through ProtectedAccessLauncher.launch (lost if the player is busy; the vars are not). The npc is
  the spawned type (a multinpc's base: NpcKilledEvent's npc.type). Loader refusals in QuestSpecsTest.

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

## Missing: hooks to build (nothing in content handles these locs yet)
- Camp ranges (pmoon_range, 3 tiles) and the building-supplies crates (pmoon_camp_supplies_1..3: as many supplies
  as camps left, plus hammer and saw); the telebox entries' refusals before the quest ("speak to the others",
  "grab the supplies", the boss entrance line).
- Supply crates (pmoon_supply_crate: herblore / fishing / hunting tools), grub sapling, pestle on grub, big-net
  fishing spot for bream, knife on bream / moss lizard, the lizard rock trap and bush (only what the quest needs).
- Talisman "Locate" (direction from the one tile), Eyatlalli's appearance, Zuma's disappearance at the Eclipse Moon.
- The nagua: spawned at 1453,3129,0 (Quest Helper), attack refused unless stage 2 at every way in (op2, spell,
  ranged); [[kills]] for 2 -> 4.
- The Moons: earlier dead flags count; the statues open from the stage that sends the player to the Moons, as one
  separate spec line, live only with the finished quest.
