package com.cricketsim.logic

import kotlin.random.Random

/**
 * My Player, part twenty-five: the shop (Career tab > Earnings > Shop). Patch 187 added the helmet and the arm guards.
 *
 * He spends his career earnings on protective gear, in three kinds: Silver, Golden and Diamond. Four items, two kinds of protection:
 *   - GLOVES and PADS cut the chance of any injury after a match: each item that is working cuts it by up to [CUT_PER_ITEM] (20%), so together by up to 40%.
 *   - The HELMET and the ARM GUARDS each stop one kind of injury (patch 187). An injury to the head (a blow to the head, a concussion) or to the arm (shoulder, forearm,
 *     elbow) is rolled as before, and then the helmet or the arm guards get a chance to stop it: [AREA_SAVE] (75%) at full strength. They do not make injuries less likely
 *     overall; they stop the ones that are about the head and the arm.
 * How well an item works depends on the level of the match against the kind of gear (the same for all four):
 *   - Silver is made for club cricket, Golden for state cricket, Diamond for international and franchise league cricket (the levels 1, 2, 3).
 *   - Gear at or above the level of the match works fully; one level below works at half strength; two levels below at a quarter ([coverage]).
 *   - A franchise league match counts as level 3, like an international one.
 * Prices follow what a player earns at each level (a club match fee is 25 dollars, a state one 120, an international 1,500 to 4,000, a contract tens of thousands):
 * Silver gloves 120 and pads 180, Golden 1,500 and 2,200, Diamond 18,000 and 26,000; helmet 250, 3,000 and 35,000; arm guards 90, 1,100 and 13,000 ([price]).
 * Buying a better kind replaces the old one (no refund); gear does not wear out.
 *
 * [SHOP_ENABLED] false closes the shop; [GEAR_PROTECTS] false keeps the shop but gloves and pads no longer change the injury chance; [AREA_GEAR_PROTECTS] false does the
 * same for the helmet and the arm guards.
 */
object CareerShop {
    const val SHOP_ENABLED = true
    const val GEAR_PROTECTS = true
    const val CUT_PER_ITEM = 0.20

    /** Patch 187: the chance a helmet or arm guards at full strength stop an injury to the head or the arm. */
    const val AREA_SAVE = 0.75
    const val AREA_GEAR_PROTECTS = true

    /** The four items, in the order the shop lists them. */
    val ITEMS = listOf("gloves", "pads", "helmet", "arm guards")

    private val TIER_NAMES = listOf("Silver", "Golden", "Diamond")
    private val GLOVES = longArrayOf(0L, 120L, 1_500L, 18_000L)
    private val PADS = longArrayOf(0L, 180L, 2_200L, 26_000L)
    private val HELMET = longArrayOf(0L, 250L, 3_000L, 35_000L)
    private val ARM_GUARDS = longArrayOf(0L, 90L, 1_100L, 13_000L)

    fun tierName(tier: Int): String = if (tier in 1..3) TIER_NAMES[tier - 1] else "No"

    fun price(item: String, tier: Int): Long {
        val t = tier.coerceIn(0, 3)
        return when (item) {
            "gloves" -> GLOVES[t]
            "pads" -> PADS[t]
            "helmet" -> HELMET[t]
            else -> ARM_GUARDS[t]
        }
    }

    fun owned(career: CareerProfile, item: String): Int = when (item) {
        "gloves" -> career.glovesTier
        "pads" -> career.padsTier
        "helmet" -> career.helmetTier
        else -> career.armGuardTier
    }

    /** True for the helmet and the arm guards, which stop one kind of injury; false for gloves and pads, which cut the chance of any injury. */
    fun isAreaItem(item: String): Boolean = item == "helmet" || item == "arm guards"

    /** What an item does, in one sentence. */
    fun ability(item: String): String = when (item) {
        "gloves" -> "Cut your chance of an injury after a match by up to 20%."
        "pads" -> "Cut your chance of an injury after a match by up to 20%."
        "helmet" -> "Stops injuries to the head, a blow to the head or a concussion: three in four at full strength."
        else -> "Stops injuries to the arm, the shoulder, the forearm or the elbow: three in four at full strength."
    }

    private fun areaWord(item: String): String = if (item == "helmet") "head" else "arm"

    /** 1 = club, 2 = state, 3 = international (and franchise league matches). */
    fun levelOf(career: CareerProfile): Int = when {
        career.isInternational -> 3
        career.isState -> 2
        else -> 1
    }

    fun matchLevel(career: CareerProfile, league: Boolean): Int = if (league) 3 else levelOf(career)

    fun levelName(level: Int): String = when (level) {
        1 -> "club"
        2 -> "state"
        else -> "international and league"
    }

    /** How well a kind of gear works in a match of this level: 1.0 fully, 0.5 half, 0.25 a quarter, 0 none. */
    fun coverage(tier: Int, level: Int): Double = when {
        tier <= 0 -> 0.0
        tier >= level -> 1.0
        level - tier == 1 -> 0.5
        else -> 0.25
    }

    /** What the chance of an injury is multiplied by (1.0 = no change; never below 0.5). Gloves and pads only: the helmet and the arm guards work in [areaSaver]. */
    fun injuryFactor(career: CareerProfile, level: Int): Double {
        if (!GEAR_PROTECTS) return 1.0
        val cut = CUT_PER_ITEM * coverage(career.glovesTier, level) + CUT_PER_ITEM * coverage(career.padsTier, level)
        return (1.0 - cut).coerceAtLeast(0.5)
    }

    /** Which item took the knock when gear saved him from an injury ("gloves" or "pads"), or null if he wears none that works here. */
    fun saverName(career: CareerProfile, level: Int, random: Random): String? {
        val g = coverage(career.glovesTier, level)
        val p = coverage(career.padsTier, level)
        return when {
            g <= 0.0 && p <= 0.0 -> null
            g <= 0.0 -> "pads"
            p <= 0.0 -> "gloves"
            random.nextDouble() < g / (g + p) -> "gloves"
            else -> "pads"
        }
    }

    /**
     * Patch 187: an injury has just been rolled. If it is about the head or the arm and he wears a helmet or arm guards that work at this level, they stop it with a chance of
     * [AREA_SAVE] times their coverage. Returns the item that took the knock ("helmet" or "arm guards"), or null if the injury goes ahead.
     */
    fun areaSaver(career: CareerProfile, level: Int, injuryName: String, random: Random): String? {
        if (!AREA_GEAR_PROTECTS) return null
        val area = CareerHealth.areaOf(injuryName)
        if (area == null) return null
        val item = if (area == "head") "helmet" else "arm guards"
        val c = coverage(owned(career, item), level)
        return if (c > 0.0 && random.nextDouble() < AREA_SAVE * c) item else null
    }

    /** What a kind of gear is for, in one sentence. */
    fun blurb(tier: Int): String = when (tier) {
        1 -> "Made for club cricket: full protection in club matches, half in state matches, a quarter in international and league matches."
        2 -> "Made for state cricket: full protection in club and state matches, half in international and league matches."
        else -> "Made for international and league cricket: full protection in every match."
    }

    /** Why this cannot be bought now, or null if it can. */
    fun canBuy(career: CareerProfile, item: String, tier: Int): String? {
        if (!SHOP_ENABLED) return "The shop is closed."
        if (career.retired) return "You have retired."
        if (tier !in 1..3) return "There is no such gear."
        val have = owned(career, item)
        if (have == tier) return "You already have these."
        if (have > tier) return "You already have better ${item}."
        val cost = price(item, tier)
        if (career.money < cost) return "You need ${CareerFinance.money(cost - career.money)} more."
        return null
    }

    /** The career after buying (unchanged if it cannot be bought). */
    fun buy(career: CareerProfile, item: String, tier: Int): CareerProfile {
        if (canBuy(career, item, tier) != null) return career
        val paid = career.copy(money = career.money - price(item, tier))
        return when (item) {
            "gloves" -> paid.copy(glovesTier = tier)
            "pads" -> paid.copy(padsTier = tier)
            "helmet" -> paid.copy(helmetTier = tier)
            else -> paid.copy(armGuardTier = tier)
        }
    }

    /** The shop's status: his money, what he wears and how well it works in his matches. */
    fun statusLines(career: CareerProfile): List<String> {
        val level = levelOf(career)
        val out = ArrayList<String>()
        out.add("You have ${CareerFinance.money(career.money)} to spend. Your matches are at ${levelName(level)} level.")
        for (item in ITEMS) {
            val tier = owned(career, item)
            val label = item.replaceFirstChar { it.uppercase() }
            if (tier == 0) {
                out.add("$label: none.")
            } else {
                val cover = coverage(tier, level)
                val works = when (cover) {
                    1.0 -> "full protection at your level"
                    0.5 -> "half protection at your level"
                    else -> "a quarter of the protection at your level"
                }
                val extra = if (isAreaItem(item)) " It stops ${Math.round(AREA_SAVE * cover * 100).toInt()}% of ${areaWord(item)} injuries." else ""
                out.add("$label: ${tierName(tier)}, $works.$extra")
            }
        }
        val cutPercent = Math.round((1.0 - injuryFactor(career, level)) * 100).toInt()
        out.add(
            if (cutPercent <= 0) "Your gloves and pads give you no protection from injuries yet."
            else "Gloves and pads together cut your chance of an injury by $cutPercent% in your matches."
        )
        return out
    }
}
