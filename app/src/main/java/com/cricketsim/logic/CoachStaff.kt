package com.cricketsim.logic

import java.util.Random

/**
 * Patch 714: the staff - four named coaches, each hired for a reason he can hear, each with a real and small effect.
 *
 * WHO THEY ARE. An assistant coach, a batting coach, a bowling coach and a fielding coach. Each one is a real choice: the men on offer differ in quality,
 * and quality costs money out of the same budget the players come from. He can hire one of each, and he can replace one he has already got.
 *
 * WHAT EACH ONE DOES, and it is said in the same words before he hires him:
 *  - The batting coach adds a point to every batting week he runs with his players, so a week of work moves a man two points instead of one.
 *  - The bowling coach does the same for a bowling week.
 *  - The fielding coach does the same for a fielding week.
 *  - The assistant coach steadies the room: with him in post the dressing room cannot fall below -4, so a bad run does not spiral.
 * Nothing they do touches a match directly. A staff member changes what a week of work is worth, or stops a slide, and that is all - a coach wins matches
 * with players, not with his staff.
 *
 * WHY THE LINE COMES FIRST. Every candidate carries the sentence he will hear about what the man does and what he costs, before he decides. Nothing about
 * a hire is hidden, and nothing about it is a surprise later.
 */
object CoachStaff {

    const val ASSISTANT = "assistant"
    const val BATTING = "batting"
    const val BOWLING = "bowling"
    const val FIELDING = "fielding"

    /** What a hired assistant keeps morale from falling below. */
    const val ASSISTANT_FLOOR = -4

    /** What one week of work is worth without a specialist in post: the same single point the week has always given. */
    const val PLAIN_WEEK = 1

    data class Role(val kind: String, val title: String, val what: String)

    val ROLES: List<Role> = listOf(
        Role(ASSISTANT, "Assistant coach", "Steadies the room: with him in post the dressing room cannot fall below -4."),
        Role(BATTING, "Batting coach", "Adds a point to every batting week you run, so a week moves a man two points instead of one."),
        Role(BOWLING, "Bowling coach", "Adds a point to every bowling week you run, so a week moves a man two points instead of one."),
        Role(FIELDING, "Fielding coach", "Adds a point to every fielding week you run, so a week moves a man two points instead of one.")
    )

    fun roleTitle(kind: String): String = ROLES.firstOrNull { it.kind == kind }?.title ?: ROLES.last().title

    /** A man he could hire: a name, the job, how good he is, and what he costs. */
    data class Candidate(val id: String, val name: String, val kind: String, val quality: Int, val cost: Int) {
        /** The line he hears before he hires him, with the effect and the money in it. */
        fun line(): String = "${name} would come in as your ${roleTitle(kind).lowercase()}. ${ROLES.first { it.kind == kind }.what} He costs $cost thousand."
    }

    /** The men on offer for one job: three, of different quality and cost, the same three until he hires one. */
    fun candidates(coach: CoachProfile, kind: String, random: Random = Random()): List<Candidate> {
        val first = listOf("Ravinder", "Anil", "Sunil", "Gurpreet", "Vikram", "Sanjay", "Harbhajan", "Deepak")
        val last = listOf("Bedi", "Nair", "Kohli", "Sandhu", "Menon", "Rathore", "Gill", "Prasad")
        val out = ArrayList<Candidate>()
        for (i in 0 until 3) {
            val quality = 1 + i // one, two and three: the more he costs, the better he is
            val name = "${first[(random.nextInt(first.size) + i) % first.size]} ${last[(random.nextInt(last.size) + i * 2) % last.size]}"
            out.add(
                Candidate(
                    id = "${coach.id}_${kind}_$i",
                    name = name,
                    kind = kind,
                    quality = quality,
                    cost = 20 * quality
                )
            )
        }
        return out
    }

    /** The staff he has, by job: the kind to the quality he hired. */
    fun qualityOf(coach: CoachProfile, kind: String): Int = coach.staff?.get(kind) ?: 0

    /** How many points a week of work in this part of the game is worth, with the man he has in post. */
    fun weekValue(coach: CoachProfile, focus: String): Int {
        val hired = when (focus) {
            CoachTraining.BATTING -> qualityOf(coach, BATTING)
            CoachTraining.BOWLING -> qualityOf(coach, BOWLING)
            else -> qualityOf(coach, FIELDING)
        }
        return if (hired > 0) PLAIN_WEEK + 1 else PLAIN_WEEK
    }

    /** Why he cannot hire this man, or null when he can. */
    fun problem(coach: CoachProfile, c: Candidate): String? = when {
        coach.budget < c.cost -> "You have ${coach.budget} left and he costs ${c.cost}, so you cannot hire him."
        else -> null
    }

    /** Hires him: the cost comes out of the budget and he is in post. Null when it is not allowed. */
    fun hire(coach: CoachProfile, c: Candidate): CoachProfile? {
        if (problem(coach, c) != null) return null
        val staff = (coach.staff ?: emptyMap()) + (c.kind to c.quality)
        return coach.copy(
            budget = coach.budget - c.cost,
            staff = staff,
            news = (coach.news ?: emptyList()) + "You hired ${c.name} as your ${roleTitle(c.kind).lowercase()} for ${c.cost} thousand."
        )
    }

    /** Lets a man go. Nothing comes back: a contract is a contract. */
    fun release(coach: CoachProfile, kind: String): CoachProfile? {
        if ((coach.staff ?: emptyMap())[kind] == null) return null
        return coach.copy(
            staff = (coach.staff ?: emptyMap()) - kind,
            news = (coach.news ?: emptyList()) + "You let your ${roleTitle(kind).lowercase()} go."
        )
    }

    /** What the staff are worth to the room: the assistant keeps it off the floor. */
    fun moraleFloor(coach: CoachProfile): Int =
        if (qualityOf(coach, ASSISTANT) > 0) ASSISTANT_FLOOR else CoachMorale.LOW

    /** The staff as one spoken paragraph, or a plain statement that there is nobody. */
    fun summary(coach: CoachProfile): String {
        val staff = coach.staff ?: emptyMap()
        if (staff.isEmpty()) return "You have no staff yet. The work is all yours."
        return ROLES.filter { staff[it.kind] != null }.joinToString(" ") { r ->
            "Your ${r.title.lowercase()} is in post (quality ${staff[r.kind]}). ${r.what}"
        }
    }
}
