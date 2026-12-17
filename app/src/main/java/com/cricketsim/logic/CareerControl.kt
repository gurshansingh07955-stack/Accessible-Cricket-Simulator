package com.cricketsim.logic

/**
 * In a career match the player's team is picked and set by its captain. When the player IS the captain ([MatchState.careerCaptain]) the player decides
 * (the XI, the toss, the openers, the bowlers, the field, the next batter, declarations, the follow-on, the new ball), as the user does in an ordinary
 * match; otherwise the game decides for his team. In a match that is not a career match the user decides.
 */
val MatchState.userSelects: Boolean get() = userSelectsFor(careerPlayerId, careerCaptain)

/**
 * Patch 496: the same answer for a caller that does not have a state yet - [MatchStateMachine.createNewMatch], which sets the opener and bowler flags
 * before there is a state to ask. It is the rule above, written once: a match with no career player is the user's, and a career match is the user's only
 * when he is the captain.
 */
fun userSelectsFor(careerPlayerId: String?, careerCaptain: Boolean): Boolean = careerPlayerId == null || careerCaptain
