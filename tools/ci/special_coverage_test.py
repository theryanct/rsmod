#!/usr/bin/env python3
"""Fixtures for special_coverage.py's registration resolver (which objs count as registered).

Each case feeds registered() small Kotlin sources and checks the resolved obj names. Prints
SPECIAL-COVERAGE-FIXTURES cases=N ok=M; exit 1 on any failure.
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import special_coverage as sc  # noqa: E402

CASES = []


def case(fn):
    CASES.append(fn)
    return fn


def reg(*texts):
    return sc.registered([(f"content/m{i}/src/main/kotlin/X{i}.kt", t) for i, t in enumerate(texts)])


@case
def direct_property():
    refs = 'object O : ObjReferences() {\n    val dragon_longsword = find("dragon_longsword")\n}\n'
    use = "registerMelee(objs.dragon_longsword, DragonLongsword(manager))\n"
    assert reg(refs, use) == {"dragon_longsword"}


@case
def loop_over_list_of_inline_finds():
    text = (
        'object DorgObjs : ObjReferences() {\n    val daggers =\n        listOf(\n'
        '            find("dttd_bone_dagger"),\n            find("dttd_bone_dagger_p"),\n        )\n}\n'
        "for (dagger in DorgObjs.daggers) registerMelee(dagger, Backstab(manager))\n"
    )
    assert reg(text) == {"dttd_bone_dagger", "dttd_bone_dagger_p"}


@case
def loop_over_list_of_properties():
    text = (
        'object G : ObjReferences() {\n    val a = find("obj_a")\n    val b = find("obj_b")\n}\n'
        "val swords = listOf(G.a, G.b)\n"
        "for (s in swords) registerMelee(s, Special(manager))\n"
    )
    assert reg(text) == {"obj_a", "obj_b"}


@case
def loop_over_function_call():
    text = (
        'object GodswordObjs : ObjReferences() {\n    val ags = find("ags")\n    val agsg = find("agsg")\n'
        '    val bgs = find("bgs")\n}\n'
        "for (sword in Godsword.entries) {\n    for (obj in sword.objs()) registerMelee(obj, special)\n}\n"
        "enum class Godsword {\n    Armadyl, Bandos;\n"
        "    fun objs(): List<ObjType> =\n        when (this) {\n"
        "            Armadyl -> listOf(GodswordObjs.ags, GodswordObjs.agsg)\n"
        "            Bandos -> listOf(GodswordObjs.bgs)\n        }\n\n"
        "    fun other(): List<ObjType> = listOf(GodswordObjs.never)\n}\n"
    )
    assert reg(text) == {"ags", "agsg", "bgs"}


@case
def reused_loop_variable_takes_its_own_loop():
    text = (
        'object O : ObjReferences() {\n    val a = find("obj_a")\n    val b = find("obj_b")\n'
        "    val firsts: List<ObjType> = listOf(a)\n    val seconds: List<ObjType> = listOf(b)\n}\n"
        "for (obj in O.firsts) registerMelee(obj, A(manager))\n"
        "for (obj in O.seconds) registerMelee(obj, B(manager))\n"
    )
    assert reg(text) == {"obj_a", "obj_b"}


@case
def same_file_list_wins_over_another_files():
    refs = 'object R : ObjReferences() {\n    val a = find("obj_a")\n    val x = find("excalibur")\n}\n'
    other = "val axes = listOf(R.x)\n"
    mine = "val axes = listOf(R.a)\nfor (obj in axes) registerInstant(obj, ::boost)\n"
    assert reg(refs, mine, other) == {"obj_a"}
    assert reg(refs, other, mine) == {"obj_a"}


@case
def unreadable_loop_resolves_to_nothing():
    refs = 'object R : ObjReferences() {\n    val x = find("excalibur")\n}\n'
    text = "for (x in listOf(foo(), bar())) registerMelee(x, S(manager))\n"
    assert reg(refs, text) == set()


@case
def function_body_stops_at_blank_line():
    text = (
        'object O : ObjReferences() {\n    val a = find("obj_a")\n    val z = find("obj_z")\n}\n'
        "for (o in k.objs()) registerInstant(o, ::boost)\n"
        "fun objs() = listOf(O.a)\n\nval unrelated = listOf(O.z)\n"
    )
    assert reg(text) == {"obj_a"}


@case
def unregistered_list_is_not_counted():
    text = (
        'object O : ObjReferences() {\n    val daggers = listOf(find("dagger_a"), find("dagger_b"))\n}\n'
        "registerMelee(objs.other, S(manager))\n"
    )
    assert reg(text) == {"other"}


@case
def registration_outside_content_is_ignored():
    got = sc.registered([("api/x/src/main/kotlin/A.kt", "registerMelee(objs.whip, S(manager))\n")])
    assert got == set()


@case
def nested_parens_in_list_items():
    body = 'find("a"), wrap(find("b"), 1), O.c'
    assert sc.list_items(body) == [("name", "a"), ("prop", 'wrap(find("b"), 1)'), ("prop", "c")]


def main():
    ok = 0
    for fn in CASES:
        try:
            fn()
            ok += 1
        except AssertionError as e:
            print(f"::error::special_coverage fixture {fn.__name__}: {e}")
    print(f"SPECIAL-COVERAGE-FIXTURES cases={len(CASES)} ok={ok}")
    return 0 if ok == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
