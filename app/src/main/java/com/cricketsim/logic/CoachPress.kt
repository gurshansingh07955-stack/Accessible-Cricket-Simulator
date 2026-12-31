package com.cricketsim.logic

import kotlin.random.Random

/**
 * Patch 691: the coach's press conference - the room he walks into after a match and at the end of a season.
 *
 * WHY THIS AND NOT A NEW ENGINE. The player's press conference already exists ([CareerPress]): a trigger that survives closing the app, a bank of
 * questions, several answers in different tones, a mood the papers hold, and one spoken line at the end. A coach faces the same room with the same
 * shape, so this reuses [PressTrigger], [PressQuestion] and [PressAnswer] and adds only what is different: the questions are about the team, the
 * selection, the board and what comes next, because a coach is asked about eleven men rather than about his own batting.
 *
 * WHAT IT CHANGES, and it is small on purpose: the press mood (how warm the reporters are towards him), and one point of the board's confidence when
 * the room went very well or very badly. Nothing else. A press conference cannot win or lose a match, and it cannot save a coach the board has
 * already decided about.
 *
 * WHAT HE HEARS. Every question and every answer is a whole spoken sentence, and the text of a question never holds a name or a number, so the same
 * words are right whatever the match was. The end of the conference is one line: what the reporters made of him, and where the board stands.
 */
object CoachPress {

    /** After a match, or at the end of a season. The two are asked different questions. */
    const val MATCH = "MATCH"
    const val SEASON = "SEASON"

    /** The four things a coach is asked about, in the order they are asked. */
    private val TOPICS = listOf("open", "match", "team", "next")

    private fun a(tone: String, mood: Int, text: String) = Triple(tone, mood, text)

    private fun q(id: String, topic: String, text: String, vararg answers: Triple<String, Int, String>): PressQuestion =
        PressQuestion(id, topic, text, answers.mapIndexed { i, (tone, mood, t) -> PressAnswer("${id}_${"abcde"[i]}", tone, mood, t) })

    // ---------------------------------------------------------------- the questions

    val BANK: List<PressQuestion> = listOf(
        // ---- the opener
        q("cp_open_1", "open", "A word on the match. How do you sum up your side's day?",
            a("Team first", 1, "The players did what we asked of them, and that is what I take from today."),
            a("Humble", 1, "We had some luck go our way, and I will not pretend otherwise."),
            a("Confident", 1, "We were the better side, and we played like it."),
            a("Careful", 0, "Ask me after I have watched it again. There is a lot I want to look at.")),
        q("cp_open_2", "open", "You have just come off the field. What are your first thoughts?",
            a("Team first", 1, "That this group keeps turning up for each other, and that is worth a lot."),
            a("Careful", 0, "That the next match is already on my mind, and there are things to fix before it."),
            a("Humble", 1, "That cricket keeps you honest. Nothing is ever as good or as bad as it looks."),
            a("Bold", 0, "That people saw what we are building here.")),
        q("cp_open_season_1", "open", "The season is over. How do you look back on it?",
            a("Humble", 1, "With gratitude for the players and the staff, and with plenty I still want to put right."),
            a("Team first", 1, "The group gave me everything, and whatever we won, they earned it."),
            a("Confident", 1, "We did what we set out to do, and I am proud of that."),
            a("Careful", 0, "It was a season of two halves. I will judge it properly once I have gone through it.")).copy(kind = SEASON),
        q("cp_open_season_2", "open", "A long season ends today. What is the feeling in the dressing room?",
            a("Team first", 1, "Quiet pride, mostly. They know what they gave."),
            a("Humble", 1, "Relief, and a bit of sadness. It is a long road and it ends suddenly."),
            a("Confident", 1, "Hunger. They want the next one to start tomorrow."),
            a("Careful", 0, "Mixed. I will know more when I have spoken to every one of them.")).copy(kind = SEASON),

        // ---- the match
        q("cp_match_win_1", "match", "A win today. What pleased you most about the performance?",
            a("Team first", 1, "That everyone contributed. When all eleven play their part, we are hard to beat."),
            a("Careful", 0, "The discipline. We stuck to the plan for long enough, and that is what won it."),
            a("Confident", 1, "The way we took the game on when the moment came. That is a choice, and we made it."),
            a("Humble", 1, "The result, more than the performance. We can play better than that.")).copy(won = true),
        q("cp_match_win_2", "match", "Your players looked well drilled out there. How much of that is the work you do in the week?",
            a("Humble", 1, "Very little of it is me. They are the ones who have to go out and do it."),
            a("Team first", 1, "It is the staff and the senior players. I only set the week up and get out of the way."),
            a("Confident", 1, "A lot of it. We worked on exactly that, and today it showed."),
            a("Careful", 0, "Some of it. But a plan is only as good as the people carrying it out.")).copy(won = true),
        q("cp_match_win_3", "match", "The opposition made you work. Were you ever worried?",
            a("Humble", 1, "Of course. In this game you are never safe, and there were nervous moments."),
            a("Confident", 1, "Not really. Once we got the game in the shape we wanted, I was comfortable."),
            a("Team first", 1, "We talked it through at the breaks, and the players sorted it out themselves."),
            a("Careful", 0, "A little. There is always one partnership or one spell that can take it away from you.")).copy(won = true),
        q("cp_match_loss_1", "match", "A defeat today. Where did it get away from you?",
            a("Team first", 1, "We were not good enough as a group. We win together and we lose together."),
            a("Careful", 0, "A few moments, and I will go through them with the players rather than in here."),
            a("Humble", 1, "The opposition were better. They deserve the credit, and we have to learn from it."),
            a("Bold", 0, "Nowhere in our ability. We beat ourselves today, and that is the honest answer.")).copy(won = false),
        q("cp_match_loss_2", "match", "You made changes to the side today. Will you look at those calls?",
            a("Careful", 0, "I will look at all of it, my own calls first."),
            a("Confident", 1, "I stand by them. A coach who changes his mind every time he loses is no use to anyone."),
            a("Humble", 1, "Possibly I got one wrong. If I did, the players will hear it from me before they read it."),
            a("Team first", 1, "The calls are mine, and the players carried them out. Nobody else takes the blame for them.")).copy(won = false),
        q("cp_match_loss_3", "match", "The table looks harder after today. How do you lift the group?",
            a("Team first", 1, "By reminding them what they are good at, and that they are not doing it alone."),
            a("Confident", 1, "They will be fine. This group has been through worse than one afternoon."),
            a("Careful", 0, "Honestly and quietly. We will look at the truth of it and then get back to work."),
            a("Humble", 1, "I do not need to lift them. They will lift each other, and I will help where I can.")).copy(won = false),

        // ---- the team, the selection, the men
        q("cp_team_1", "team", "There are players in that dressing room who did not play today. How do you keep them with you?",
            a("Team first", 1, "By telling them the truth about where they stand, and by needing them next week."),
            a("Careful", 0, "One conversation at a time. A man who has been left out needs to hear why from me, not from the paper."),
            a("Confident", 1, "They know my door is open and my reasons are cricket reasons. That is usually enough."),
            a("Humble", 1, "It is the hardest part of the job, and I do not always get it right.")),
        q("cp_team_2", "team", "How much of your job is coaching, and how much is picking the right eleven?",
            a("Careful", 0, "More picking than people think. You cannot coach a side into a shape it does not fit."),
            a("Team first", 1, "Neither, really. The job is making sure eleven men know exactly what is expected of them."),
            a("Confident", 1, "Both, and I am comfortable with both. I will back my calls and coach the players I have."),
            a("Humble", 1, "The coaching is the easy part. Choosing who to leave out is the part that keeps you awake.")),
        q("cp_team_3", "team", "Your senior players carry a lot of the side. How do you manage them through a long season?",
            a("Team first", 1, "By trusting them with more, not less. They know their own bodies better than I do."),
            a("Careful", 0, "Load, rest and honesty. A tired player who says he is fine is the most dangerous man in the squad."),
            a("Humble", 1, "I ask them. Most of the time they tell me the truth, and I listen."),
            a("Confident", 1, "I tell them when they are playing and when they are not, early. No surprises, no guessing.")),

        // ---- what comes next, and the board
        q("cp_next_1", "next", "What does your side need before the next match?",
            a("Careful", 0, "A bit of work on the basics, and a day off. Both are needed."),
            a("Team first", 1, "The same again from the group, and a little more from the men who are due."),
            a("Confident", 1, "Nothing we do not already have. We need to do it better for longer."),
            a("Humble", 1, "Time, mostly. This is a side that is still learning what it is.")),
        q("cp_next_2", "next", "There is talk about your future here. Does that reach you?",
            a("Careful", 0, "It reaches me the way weather reaches me. I cannot do much about it, so I coach."),
            a("Confident", 1, "I have a job and a contract, and I am getting on with it. The rest is for other people."),
            a("Team first", 1, "The players should not have to read about their coach's future. I keep it away from them."),
            a("Humble", 1, "I know how this works. A coach is only as good as his last few results, and I accept that.")),
        q("cp_next_3", "next", "What would you say to the people who watch this side every week?",
            a("Team first", 1, "That these players are worth turning up for, and they are giving everything."),
            a("Humble", 1, "Thank you for coming, and I am sorry when we do not give you a better day."),
            a("Confident", 1, "Keep watching. This side is going somewhere, and it will be worth it."),
            a("Careful", 0, "Judge us at the end of the season, not in the middle of it.")),
        q("cp_season_verdict_1", "next", "The board will judge this season. What is your case to them?",
            a("Careful", 0, "That they should look at the whole season, and at what this squad was when I took it."),
            a("Confident", 1, "That we did what was asked of us, and we did it the right way."),
            a("Team first", 1, "That the players earned whatever credit there is, and I will take the rest."),
            a("Humble", 1, "That I will accept their judgement, whatever it is, and get back to work.")).copy(kind = SEASON),
        q("cp_season_verdict_2", "next", "If the board asked you what this side needs to go one better, what would you say?",
            a("Careful", 0, "Two or three players in the right places, and a season without the injuries."),
            a("Team first", 1, "Time together. This group is still becoming a group."),
            a("Confident", 1, "Nothing much. I would back this squad against anyone in the competition."),
            a("Humble", 1, "Better coaching from me, first of all. Then we can talk about players.")).copy(kind = SEASON)
    )

    /**
     * The questions for one conference: four, one from each topic, picked by the trigger's seed so the same conference comes back the same if the app
     * is closed and opened again. A question that does not fit the match (a win question after a defeat) is never asked.
     */
    fun questionsFor(t: PressTrigger): List<PressQuestion> {
        val random = Random(t.seed)
        val used = HashSet<String>()
        val out = ArrayList<PressQuestion>()
        TOPICS.forEach { topic ->
            val options = BANK.filter { it.topic == topic && it.id !in used && fits(it, t) }
            if (options.isNotEmpty()) {
                val pick = options[random.nextInt(options.size)]
                used.add(pick.id)
                out.add(pick)
            }
        }
        return out
    }

    private fun fits(q: PressQuestion, t: PressTrigger): Boolean =
        (q.kind == null || q.kind == t.kind) && (q.won == null || q.won == t.won) && (q.big == null || q.big == t.big)

    /** The trigger for a match: the competition's name, whether his side won, and whether it was a big occasion. */
    fun afterMatch(place: String, won: Boolean, big: Boolean, random: Random = Random.Default): PressTrigger =
        PressTrigger(kind = MATCH, won = won, big = big, seed = random.nextLong(), place = place)

    /** The trigger for the end of a season: the competition that has just finished. */
    fun afterSeason(place: String, won: Boolean, random: Random = Random.Default): PressTrigger =
        PressTrigger(kind = SEASON, won = won, big = true, seed = random.nextLong(), place = place)

    /** How warm the reporters are towards him, in one spoken line. */
    fun pressLine(coach: CoachProfile): String = when {
        (coach.pressConferences ?: 0) == 0 -> "You have not faced the press yet."
        coach.pressMood >= 8 -> "The press are warm towards you."
        coach.pressMood <= -5 -> "The press have turned cool towards you."
        else -> "The press are fair with you."
    }

    /**
     * The conference is over: the press mood moves by what he said, the board's confidence moves by one point when the room went very well or very
     * badly, and a line goes into his news. Returns the coach and the one sentence he hears.
     */
    fun finish(coach: CoachProfile, trigger: PressTrigger, answers: List<PressAnswer>): Pair<CoachProfile, String> {
        val total = answers.sumOf { it.mood }
        val dominant = answers.groupBy { it.tone }.maxByOrNull { it.value.size }?.key ?: "Careful"
        val headline = when (dominant) {
            "Humble" -> "you came across as humble and honest about your side."
            "Team first" -> "you put the players first, and the reporters liked it."
            "Confident" -> "your confidence in the group impressed the room."
            "Bold" -> if (total < 0) "your words split opinion in the papers." else "your bold words made the headlines."
            else -> "you gave little away, and the reporters left with little to write."
        }
        val boardMove = when {
            total >= 5 -> 1
            total <= -5 -> -1
            else -> 0
        }
        val mood = ((coach.pressMood ?: 0) + total).coerceIn(-30, 30)
        val updated = coach.copy(
            pressMood = mood,
            pressConferences = (coach.pressConferences ?: 0) + 1,
            boardConfidence = (coach.boardConfidence + boardMove).coerceIn(0, 100),
            news = (coach.news ?: emptyList()) + "${trigger.place} press conference: $headline"
        )
        val feeling = when {
            total >= 5 -> "The reporters leave happy with you."
            total >= 0 -> "A fair press conference: the reporters have what they need."
            else -> "Some of your answers did not go down well."
        }
        val board = when {
            boardMove > 0 -> " The board noticed."
            boardMove < 0 -> " The board noticed that too."
            else -> ""
        }
        return Pair(updated, "Press conference over. $feeling$board ${pressLine(updated)}".trim())
    }

    /** He sends his assistant instead: the reporters notice, and the mood slips a little. */
    fun skip(coach: CoachProfile, trigger: PressTrigger): Pair<CoachProfile, String> {
        val updated = coach.copy(
            pressMood = ((coach.pressMood ?: 0) - 1).coerceIn(-30, 30),
            pressConferences = (coach.pressConferences ?: 0) + 1,
            news = (coach.news ?: emptyList()) + "${trigger.place}: you sent your assistant to the press conference, and the reporters noticed."
        )
        return Pair(updated, "You sent your assistant instead. ${pressLine(updated)}".trim())
    }
}
