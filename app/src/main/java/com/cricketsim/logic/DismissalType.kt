package com.cricketsim.logic

/**
 * Ported from an inline union type used throughout helpers/matchState.tsx
 * and helpers/matchEngine.tsx (`"bowled" | "caught" | "lbw"`, appearing
 * on BallOutcome.dismissalType and PendingDismissal.dismissalType).
 * Pulled out into its own file since BallOutcome.kt needs it now, ahead
 * of the full MatchState.kt port.
 */
enum class DismissalType { BOWLED, CAUGHT, LBW, RUN_OUT, STUMPED, CAUGHT_AND_BOWLED,
    // Patch 594: a man who leaves the field hurt. NOT a wicket - he is not out, the score does not move, and he can bat
    // again later under the laws - so nothing that counts wickets may count this.
    RETIRED_HURT }
