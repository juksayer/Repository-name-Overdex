# Battle rulebook

Started November 11, 2026 from the trainer's if/then notes. This is the home for
battle facts, proposed inference rules, exceptions, and acceptance examples.
Keep adding notes here; no separate repository is needed. This document is a
specification, not executable configuration and not proof of implementation.

The [current reader and event audit](battle-event-rules.md) describes what the
app actually does. The [reader inventory](reader-calibration-inventory.md)
records calibration and recognition gaps. A rule becomes an implemented feature
only when its code, checks, and recorded-battle evidence are linked here.

## Terms and scope

- **Remaining/conscious** means not knocked out, whether on the field or on the
  bench. **Active** means the single Pokémon currently on the battlefield.
- These count rules concern a standard three-Pokémon team within one Match.
  A six-Pokémon tournament roster is not the three selected for this battle.
- **Bright/unfaded** Poké Balls count remaining Pokémon. Faded icons still occupy
  their badge positions; counting every circular icon would always give three.
- A **fresh valid reading** belongs to the correct side and Match, has its
  original frame time, and comes from a visible native game badge. A hidden,
  covered, missing, unreadable, or retained Overdex badge is not a zero reading.
- **Source-frame calibration** follows the image from acquisition through
  publication and delayed reading. If multiple readers inspect the same crop
  on that image, they use the same coordinates and native badge check. A
  later edit or a later badge sighting cannot relocate earlier evidence.
  A buffered image without a published bitmap can reuse a previously verified
  opponent row from the same Match, attempt, stream and viewport. It still
  needs its own readable pixels to contribute a count.
  [Frame assignment](../../app/src/main/java/com/example/overdex/battle/observation/BattleFrameGeometry.kt)
  · [Buffer checks](../../app/src/test/java/com/example/overdex/battle/observation/BattleFrameGeometryTest.kt)
  · [Recorded badge checks](../../app/src/androidTest/java/com/example/overdex/battle/observation/BattleFrameGeometryDeviceTest.kt)
- **Landmark reports** compare visible shapes with the layout assigned to that source
  frame. If a shape extends outside a box, record the discrepancy for review. Leave
  the crop, profile, reader recovery and battle evidence unchanged. If the anchor
  is missing, masked, ambiguous or unsupported, leave its coordinates unknown.
  For a ball, follow the pale shell below its red or dark center while it remains
  distinct from the nearby badge. Stop at a gap so the rounded badge corner cannot
  extend the measurement. An icon row cannot supply a count through this diagnostic.
  A bar's horizontal position alone cannot establish its owner or an impact.
  [Recording checks](../verification/2026-12-19-battle-landmarks.md)
- **Calibration proposals** are for review only. If three distinct, source-ordered
  images within two seconds agree on the same clipped edge, a bounded proposal
  can be frozen and scored on later images. Never let the supporting images
  score their own correction. A proposal cannot move a reader or supply testimony.
  For HP history, measure each axis within one identified appearance. Keep the
  outer bar edges separately so changes in width cannot create center travel.
  A return, another match or a bar crossing lanes cannot extend an appearance.
  [Calibration and travel checks](../verification/2026-12-20-calibration-proposals.md)
- **HP search history** is a report-only hint. If the cited identity arrived
  after the HP image, score that fit separately from a name available in time.
  A previous match cannot assign a bar to a Pokémon, confirm a hit or justify
  skipping wide recovery. [Earlier-match trial](../verification/2026-12-20-hp-travel-search.md)
- **Ambiguous HP outlines.** When three to nine shapes survive overlap removal,
  check the rails and both end caps in the same image before assigning sides.
  Merge duplicates by their verified edges. Require exactly two complete outlines
  and both ordinary ownership checks. If the search margin is hidden, more than
  nine shapes remain or the pair is uncertain, leave the assignment open.
  Geometry alone establishes no HP change, survival or faint.
  [Mimikyu and Bastiodon checks](../verification/2026-12-20-hp-geometry.md)
- **First HP acquisition.** If the first two shapes disagree on bar size in
  both directions, verify the rails and caps before taking either as a size
  reference. A single surviving outline still needs an unambiguous side.
  An occluded competitor cannot be ruled out. This prevents a strip of sprite
  art during GO from setting the bar dimensions for the entire appearance.
- **Automatic HP search in debug builds.** Three distinct ordinary source
  frames within four seconds may guide later opponent acquisition. Each needs
  a complete, unobscured pair in the two ordinary lanes, confidence of at least
  0.85 per side and at least one live column on each bar. The opponent centers
  must agree within 1% of frame width (minimum two pixels). A moving orange
  trail can teach position while a percentage is still unavailable. Empty and
  orange-only bars cannot teach. A switch breaks an unfinished group. A change
  of capture source, profile or search territory clears the estimate.
  Shift at most a quarter of the original search height on later frames only.
  Preserve the saved profile, player search, active tracks and full recovery
  area. Learning cannot establish damage, survival, identity or fainting.
  [Calibration and recovery checks](../verification/2026-12-20-hp-acquisition.md)
- **Result** (win/loss/tie/unknown), **ending reason** (all knocked out,
  concession, timeout, unknown), and **capture stopped** are separate facts.
  Stopping observation does not establish that the battle ended.

Pokémon GO's [official battle guide](https://pokemongo.com/news/pokemon-go-world-championship-2023-pvp-basics)
describes three-Pokémon teams, bright Poké Balls as remaining Pokémon, and
timeout decisions using remaining Pokémon followed by HP. Retrieved November
11, 2026; the guide is dated 2023. This rulebook does not hard-code its old timer
durations or assume that one active HP bar supplies a complete timeout comparison.

## More than one way to confirm a battle event

**EVIDENCE-ALT-01 — design requirement (December 13).** Every battle-event
confirmation gate must accept more than one independently sufficient evidence
path. A path can be a direct observation or a combination of independent
observations that, in source order, rules out the credible alternatives.
Think OR between sufficient paths and AND within a path that needs several
observations. One missing reader must not veto a different path that meets its
own evidentiary requirements. A reader wake, overlapping copies of one cue,
and the absence of contradictory testimony do not count as independent proof.

For a faint, a verified native ball-count drop proves the team loss even if
identity or cause is unresolved. A separate candidate path without badge
evidence is a landed hit, the outgoing Pokémon's localized departure cry,
and independent evidence of a forced replacement or depleted HP for the
same appearance. Rule out a living switch, a shield or interruption where it
contradicts the proposed cause, and competing attacks before assigning cause.
An observed cry is not automatically a faint cry. A supported faint can stand
even if the attack responsible is unresolved.

Record an indirect conclusion as inferred with its source references; never
manufacture a raw measurement or an exact timestamp. If a second path later
agrees, attach its evidence to the same event. If evidence conflicts, keep the
conflict visible and leave unsupported details open. Replay readiness and
match/attempt boundaries are not battle-event confirmations and stay intact.

**Saved replacement prompts and readiness.** If replacement-prompt OCR times
out or is temporarily unavailable, continue preparation only when each
affected episode independently has a single native player count loss
attributed to its outgoing appearance in source order. A different
appearance, an ambiguous count loss, or a separate unresolved episode does
not satisfy that requirement. Continue the other required Replay readers;
this route creates no prompt testimony, damage reading or KO credit.

**Acceptance:** Run each path with the other path's readings and any cached
conclusions that depend on them withheld. Check for one event with both paths
present, the same event with either sufficient path alone, and no false event
in a matched negative. This specifies the design, not current coverage. Start
with a recorded non-final faint and a living-switch control before widening.

## Team-count facts

These are the intended meanings of validated badge observations, not a claim
that the current pixel reader reliably produces every value.

| Rule | If the native three-slot badge reader reports… | Then… |
| --- | --- | --- |
| TEAM-01 | 3 unfaded and 0 faded Poké Balls | 3 Pokémon remain; 0 have been knocked out. |
| TEAM-02 | 2 unfaded and 1 faded Poké Balls | 2 Pokémon remain; 1 has been knocked out. |
| TEAM-03 | 1 unfaded and 2 faded Poké Balls | 1 Pokémon remains; 2 have been knocked out. |
| TEAM-04 | 0 unfaded Poké Balls | Reject the reading. Retain the source for inspection and the last valid count with its capture time. The game keeps the last ball visible. An independently confirmed final faint establishes zero survivors (END-03). |

These apply symmetrically to the player and opponent. Their inverse describes
the expected native badge: if one Pokémon remains, two icons should be faded.
An expected state is not a new pixel observation. If independently observed
facts disagree, preserve both and request a fresh check.

| Rule | Condition | Required behavior / boundary |
| --- | --- | --- |
| TEAM-05 | A newer valid count decreases within the same Match, even if recognition arrives out of order. | Record the team loss and reconcile all candidates against original capture-time appearance history. Cite the source counts. Name a faint only when ownership is uniquely supported; neither the current nor immediately previous displayed Pokémon is an automatic answer. |
| TEAM-06 | The first usable reading is already 2 or 1. | The total number knocked out is known from the badge. Earlier faint identities and exact times can remain unknown; do not fabricate earlier events. |
| TEAM-07 | A reading skips from 3 to 1. | Two team members have been knocked out in the intervening interval. Do not invent two exact faint times or assign both to the current Pokémon. |
| TEAM-08 | A later reading appears to increase the surviving count in the same ordinary Match. | Preserve the conflicting measurement, reject an automatic revival, and reacquire independent evidence. Match/attempt boundaries must prevent cross-battle mixing. |
| TEAM-09 | The native badge is hidden or a previously recorded frame is marked as containing a copied badge. | Preserve the last reading with its source time and availability. Only a readable native badge can supply a new count. |
| TEAM-10 | An independent faint is recognized. | Reconcile the expected remaining count and request a native badge check. Never feed the expected count or faded HUD back into the raw count witness. |
| TEAM-15 | A valid independent last-Pokémon count belongs to the same ordinary Match and no contradictory later count or observation reset intervenes. | Its original source time may continue supporting a later independently qualified terminal sequence while the event-driven ball reader sleeps. Elapsed time alone does not restore knocked-out Pokémon or require a replacement count. This historical constraint is neither a new current reading nor proof that the last Pokémon remains alive; the charge, owned visual sequence and result still need their own evidence. |
| TEAM-16 | A side’s active-name crop was captured before Match Start, or a possible cry wakes a name check. | Preserve the crop, sound, and capture times. Before Match Start, take the player’s ordered team from trainer configuration or the designated Choose Your Party readers. A pre-start badge guess or possible cry cannot fill or replace a team slot or own an attack. After Match Start, a repaired badge name needs a visible native badge or independent support for that Pokémon on that side. If the countdown was missed, the first independently observed combat event can establish that the battle is underway. Black out the visible Android status bar on the copy sent to OCR. |

The November 22 paired Turtonator match provides a regression case. The Moondrop
read `VoLTE 92)` as Polteageist 20.21 seconds before Match Start. The Pixel had
Turtonator in its first configured slot. The opponent HP pulse and damage tick
at 0:02.46 remain evidence of a hit even when its original owner is rejected.

If an opponent Poké Ball check expires unanswered, a fresh reading of the native opponent species badge or its shield count can reopen the ball crop once for three seconds. The ball reader still needs two independently captured, readable strips. Repeated sightings after confirmation leave the reader asleep.

TEAM-15 follows the trainer's event-driven reader assignment and the
[player terminal coverage audit](../verification/2026-11-12-player-terminal-coverage.md).
The shared final-charge resolver and its delayed-count regression implement this
scope; it is not a general permission to treat retained presentation as evidence.

## Outcome rules and exceptions

These are proposed domain/inference requirements. The current registered faint
path uses count decreases; this document does not enable count-only results or
add missing tie/concession recognition.

| Rule | If… | Then… |
| --- | --- | --- |
| END-01 | At the resolved terminal state the opponent has 0 remaining and the player has at least 1. | This supports a player win by elimination. Check/retain decisive result evidence and keep the inferred basis distinct from observed result text. |
| END-02 | At the resolved terminal state the player has 0 remaining and the opponent has at least 1. | This supports a player loss by elimination. Apply the same evidence requirements as END-01. |
| END-03 | The last active Pokémon on a side faints. | Infer zero survivors on that side. The native team badge retains its last ball through the transition to the result. A zero-ball reading is a reader error. Preserve one as the last measured count and the faint as a separate conclusion. Resolve both sides before choosing an elimination or simultaneous-KO outcome. |
| END-03a | A native entry announcement appears after a previously confirmed count. | Recheck the ball strip on the source frame when available. Confirm a decrease on independent captures, using each capture’s own time. The incoming name and later evidence of survival can identify the outgoing Pokémon. An unchanged count also occurs on a living switch. |
| END-04 | Both final Pokémon faint in the same terminal resolution, leaving 0 on both sides. | Treat this as a possible simultaneous-KO/tie case. Do not award a win solely because the opponent reached zero. Preserve the game's displayed result separately from tie/reward interpretation. |
| END-04a | The saved result reads GOOD EFFORT. Once publication drains, both active last Pokémon have separately localized, overlapping departure cries with matching onsets (within 5 ms) and no subsequent survival, replacement, continued play, or concession. | Resolve a draw before choosing a losing side. Preserve the original text and provisional decision. Retain each cry’s source time and one faint per side. Independently check each side’s moves against the saved audio and preceding cadence. A supported pair shares one inferred landing instant. Missing attack audio leaves that credit open. A count loss naming a later survivor may be reassigned only with evidence identifying the outgoing Pokémon and its empty bar. |
| END-04b · simultaneous Fast Move timing | END-04a already established two reciprocal Fast Move credits. In the uninterrupted final matchup, two independently linked, comparable HP decreases fit one recorded move duration apart. The last paired red bars support survival until just before the next beat. | Advance the two measured HP transition windows by two durations and one duration respectively. Use the latest shared time after both sounds and the last red frame, before the cries. Retain the input references and mark the landing as estimated. Both attacks and both HP changes share this instant. Keep each faint at its own cry. A gap, contradiction, later live column or missing support leaves the cry fallback in place. This timing estimate supplies no additional move, energy, measured zero or proof of damage settlement. [December 21 Pixel draw](../../app/src/test/java/com/example/overdex/battle/archive/RecordedSimultaneousFaintTest.kt) · [Timing controls](../../app/src/test/java/com/example/overdex/battle/archive/SimultaneousFastImpactTest.kt) |
| END-05 | A battle ends with 1, 2, or 3 opponent survivors, while the player's state or ending reason is unknown. | Survivors alone do not establish a loss. The opponent could have conceded, or time could have expired. |
| END-06 | A battle ends with 1, 2, or 3 player survivors, including an active Pokémon with nonzero HP, while the opponent's state or ending reason is unknown. | Survivors alone do not establish a win. The player could have conceded, or time could have expired. |
| END-07 | A concession is independently established and attributed. | The conceding side loses even if it still has conscious Pokémon. Distinguish directly observed exit/confirmation, inference, and trainer testimony. |
| END-08 | A timeout is independently established. | Use both teams' terminal survivor counts and, where required, sufficient HP evidence under the verified timeout rule. A single active bar or stale badge is insufficient. Await the game result if evidence is incomplete. |
| END-09 | A black transition or capture gap interrupts play. | Open an appropriate bounded result check when supported by battle context. The transition alone establishes neither concession nor outcome. |
| END-10 | Result or ending reason remains ambiguous. | Keep unknown fields explicit. A trainer can mark a win or loss by concession in Replay. Keep that entry attributed to the trainer and preserve the original result and battle observations. |
| END-MEDAL-01 — proposed | After this battle, a medal or progress award independently verified to require winning this battle appears while its result is unresolved. | Use its first verified capture as fallback evidence for a win and a single Match End. A later YOU WIN can corroborate that result. Before enabling, compare the specific award against loss, concession and unrelated progress screens. Its time establishes when the result was visible; attack and KO credit still require battle evidence. |
| END-ROCKET-01 | After battle entry and a gap in ordinary battlefield HP, the Rocket reward card shows both **SUMMARY** and **Grunt Defeated** in one capture. | Record an observed win at the capture time. Preserve the summary crop and raw OCR. Grunt dialogue, a generic reward card, and a black transition remain insufficient. This rule establishes the result only. |
| RECORD-01 | The same Match contains positive mode evidence at entry or a verified Rocket result label. | Count its observed result under that battle mode. Ranked matchmaking status and a rank badge must agree on one versus frame. A Great League party screen can be shared with training and direct challenges. Missing or conflicting mode evidence leaves the record unclassified and outside ranked totals. |

**END-07a — trainer clarification, concession before terminal damage.** When the opponent has independently conceded and exited, their Pokémon may remain briefly on the field and take damage while the concession is being registered. Count the ending as a concession. Preserve observed attacks, HP depletion and departure as source evidence, but do not count a KO or faint or award finishing credit for that terminal exchange. A faint established before the concession remains eligible for normal credit. A result screen or post-exit animation alone cannot establish the ordering. Leave the cause unresolved when concession or timing is unverified. Runtime behavior and recorded controls remain to be validated.

**Completed Replay, player concession.** A recent player surrender prompt, a verified live player HP reading at the prompt, two consecutive dark exit frames, and GOOD EFFORT confirming a recorded loss within ten seconds support an inferred loss by concession. A canceled prompt, resumed combat, or an observed connection interruption breaks the sequence. Place the reason at the recorded loss. Preserve earlier attacks and their original damage ticks. The concession supplies no faint or finishing-hit credit.

The result reader may pass over “Surrender and exit?” when assessing how promptly it reads the outcome. A concession with a known side still needs independent support for who exited. A prompt that was read retains its original timestamp.

### Opponent concession review — November 20

An independently confirmed concession and a confirmed final Incinerate KO both
went through a black transition before **YOU WIN**. The frames just before the
transition differ: Galvantula remained visibly alive in the concession, while
Vaporeon contracted and disappeared in the KO. The last archived ball count can
remain one in either case. An obscured or stale HP bar, an interruption, or a
missing final attack does not settle the ending reason.

Proposed witness scope under END-07 and END-09: preserve a bounded, source-timed
view of the last battlefield and the transition, including the opponent's
position, whole HP bar and team badge when visible. Let the ending resolver
use this with the existing result witness and independent KO evidence. A
visible live opponent through the exit supports a live withdrawal; an attributed
concession requires stronger cause evidence or separately attributed trainer
confirmation. Keep timeout, connection loss and uncertain departures distinct.
This is a capture and evaluation proposal, pending held-out validation.

**December 5 follow-up, Moondrop `f66ac460`.** Sean directly reports seeing
the opponent quit with two Pokémon remaining. Preserve as trainer testimony.
The archived two-ball reading, still-living Morpeko after Incinerate, and
subsequent YOU WIN support a surviving-side exit and contradict that hit
being the final KO. For automatic classification, compare fresh same-appearance
HP and the team badge through the actual battlefield-to-result transition.
Give greater weight to continuous observed survival or a clear exit cue than
to an absent burst or cry; count missing cues only when the relevant reader and
frames were available. Match length is context, not a rule. Check for explicit
timeout, connection messages, capture gaps, later combat or departure, and
a player surrender prompt. Don't infer why the opponent exited when those
causes cannot be distinguished. Keep trainer-confirmed, automatically
inferred, and unknown endings separate when counting win-by-concession stats.
No automatic opponent-concession rule is active from this example alone.

**December 7 follow-up, Moondrop `58cc1f6e`.** The trainer confirmed an opponent
concession. Dedenne had a verified faint, then two separately captured native
`Go, Mimikyu!` banners showed the next opponent before the win. A verified
late send-in closes the prior appearance and prevents promoting its earlier
faint to the match-ending KO. On a completed save, review the bounded native
announcement crops after an independently established opponent faint when a
valid preceding ball count leaves a replacement possible. An exact canonical
name needs two distinct source images or directly cited accepted text. Exclude
player-roster names, conflicting reads, and crops with capture masks. Keep the
first supporting capture time and cite both the original observations and the
faint. The result confirms the winner. The archived entry provides no new hit,
HP amount, or automatically attributed concession.

**Likely concession from the final field.** After the accepted match evidence
has drained, two fresh whole-bar readings with settled surviving HP, a native
dark transition, and the following recorded win or loss support an inferred
concession on the losing side. Qualify both readings for the same active pair,
and verify the transition from separate source frames. The result confirms the
winner on its own clock. A departure cry or burst, contradictory HP, a new
attack or switch, resumed battle, or an observed connection interruption or
timeout leaves this concession inference unresolved. An absent cry or burst
adds no positive evidence. Retain each earlier confirmed hit and faint. Show
the cause as likely and stop Replay combat at the observed transition, without
creating a faint, an attack, or a new result. If a strong alternative is
recovered before playback, withhold the inferred label and retain the saved
decision and its sources for review.

### Result-label observations and supporting motion — November 11

The trainer noted that `W` in YOU WIN and `FF` in GOOD EFFORT can distinguish
the two expected labels even when much of the lettering is missing. This is a
result-screen interpretation rule, not permission to recognize those letters
inside arbitrary battle text. The source's position, lettering size, complete
remaining text, and independent frames matter.

| Rule | If… | Then… |
| --- | --- | --- |
| END-11 | A preserved result crop contains a unique strong partial of YOU WIN or GOOD EFFORT, with large central lettering and sufficient matching characters. | Interpret the expected label with its measured geometry and explicit partial-label basis; retain and cite the original OCR. The implemented examples include `OOD EFFOR` and `oU WINy`. |
| END-12 | Only a weak `W`/`WIN` or `FF`/`EFF` signature remains, at result scale in its expected title position. | Require two distinct source frames separated by 100 ms through 3 s, supporting the same outcome. RAW and contrast treatments of one frame are one observation. Ordinary WATER PULSE or SUPER EFFECTIVE text does not become a result because it contains W or FF. |
| END-13 — proposed | A trainer's victory jump or loss head-drop is recognized as a temporal sequence after a battle. | Treat it as a proposed independent supporting result witness. It needs a calibrated trainer region, labeled real positive and negative sequences, and bounded after-battle attention. A single still pose, generic vertical motion, or an animation name is insufficient. No such motion classifier is implemented in this slice. |

The motion proposals supplement the two expected text labels; they do not
establish elimination, concession, or timeout by themselves. See the exact
implemented text thresholds and boundaries in
[battle-event-rules.md](battle-event-rules.md#partial-result-label-recognition--november-11).

## Evidence and presentation must agree without feeding each other

The native game badge is an input. A count measurement is testimony about that
input. Faint reconciliation and match-result reasoning consume testimony. The
HUD and Replay display the resulting understanding. While Pokémon GO hides its
badge, leave that area clear. Resume reading at the next eligible native frame.

An old badge image cannot reset a newer accepted count, clear a confirmed faint,
or serve as a new count reading. Conversely, the need to keep the overlay out of
capture must not make native badge acquisition permanently unavailable. Track
that as a capture-availability problem, not a newly observed survivor count.

## Implementation and acceptance status

| Area | Status on November 11, 2026 |
| --- | --- |
| Raw player/opponent Poké Ball readers | Present; live reliability and missing sampling remain under review. |
| Decrease-based faint inference | Source-time history is rebuilt after delayed observations. Count increases do not create losses; ambiguous owners remain unresolved, and later independent survival evidence can revise attribution. Named faints require a uniquely supported candidate. See [Step 1 verification](../verification/2026-11-11-faint-attribution.md). This does not prove every skipped multi-loss count is fully resolved. |
| Receipt-based resource wake-up windows | Implemented and unit-tested November 10; see [verification](../verification/2026-11-10-reader-wake-up-windows.md). The three November 11 Moondrop recordings used the preceding installed build. |
| Retained badge self-observation protection | Live badge copying removed December 7, 2026. Readers still reject copies explicitly masked in review frames, and the remaining HUD stays subject to its own capture exclusions. |
| Partial result-label interpretation | Implemented with raw OCR/source times retained and separately cited typed acceptance. Weak signatures require independent-frame confirmation. Installed on the Moondrop November 11 with saved records/calibration verified unchanged; live-battle validation is pending. See [verification](../verification/2026-11-11-partial-result-labels.md). |
| Victory-jump / loss-head-drop result support | Proposal only; no calibrated motion recognizer or live acceptance evidence. |
| Inactive-card HP | Older reader has demonstrated false positives; not a validated capability. |
| Switch-lockout recognition | Missing; raw shading crops or the central decision timer do not substitute for a lockout recognizer. |
| Forced-replacement text witness | Implemented with an adjustable crop, bounded attention, preserved OCR and player-side follow-up checks. Real-screenshot emulator checks passed; installed on Moondrop, with fresh live acceptance pending. See [Step 2 verification](../verification/2026-11-11-finishing-observation-windows.md). The prompt itself does not assign a faint. |
| Aggregate-count, elimination, concession and timeout requirements above | The count-loss attribution portion has the Step 1 implementation described above. Automatic elimination/concession/tie/timeout conclusions remain separate specifications where no linked implementation establishes them. This document itself changes no app behavior or archived records. |

The [November 11 Moondrop review](../verification/2026-11-11-moondrop-team-count-review.md)
documents the three new recordings, the missing intermediate two-ball crops,
incomplete 3 → 1 faint accounting, and result-crop/OCR failures. It does not
confirm the retained-badge feedback hypothesis.

Acceptance examples for future changes:

1. Native counts 3 → 2 → 1 establish two team losses. A subsequent zero reading adds no loss. An independently confirmed final faint establishes the third loss exactly once while the last measured badge count stays at one.
2. A saved three-ball overlay never resurrects a Pokémon after a valid count of 2.
3. A badge hidden during charge resolution can be reacquired afterward without
   requiring the missing faint to have already been confirmed.
4. An initial count of 1 establishes two prior KOs without invented identities or times.
5. A 3 → 1 gap preserves two KOs with unresolved timing/ownership where needed.
6. A blank/obscured badge is unavailable, while three visible faded icons can
   support a literal zero.
7. Either side can concede while all three Pokémon remain; survivor-only rules
   do not override the actual result.
8. Timeout and simultaneous final KOs cannot be forced into an elimination win
   from one side's stale or incomplete evidence.
9. A fresh battle gets its own baseline; prior results/counts cannot leak into it.

## Original trainer notes — November 11, 2026

Preserved verbatim below. The normalized rules above clarify “active” versus
“remaining,” unfaded versus all icons, and exceptions to the outcome proposals.
Items 4 and 5 describe an early expectation about the final ball. TEAM-04 and END-03 give the corrected rule for the native badge.

1. “if 3 pokeballs are in a Team Info badge, then all three pokemon on that team are still conscious.”
2. “if 2 pokeballs are in a Team Info badge, then one pokemon on that team has been KO'd.”
3. “if 1 pokeball is in a Team Info badge, then two pokemon on that team has been KO'd.”
4. “if 0 pokeballs are in a Team Info badge, then all three pokemon on that team have been KO'd.”
5. “if 1 pokemon remains on the opponent team, and it faints, then all of the pokeballs must be faded and the user wins.”
6. “if 1 active pokemon remains on the opponent team, then two of the pokeballs must be faded.”
7. “if 2 active pokemon remain on the opponent team, then one of  the pokeballs must be faded.”
8. “if 3 active pokemon remain on the opponent team, then none of the pokeballs can be faded.”
9. “if 3 active pokemon remain on the opponent team at match end, then the result is a loss.”
10. “if 2 active pokemon remain on the opponent team at match end, then the result is a loss.”
11. “if 1 active pokemon remains on the opponent team at match end and player has no active pokemon left, then the result is a loss.”
12. “if 3 opponent pokemon have been KO'd, then the result of the match is a win.”
13. “if 3 player pokemon are still active at match end, then the result is a win.”
14. “if 2 player pokemon are still active at match end, then the result is a win.”
15. “if 1 player pokemon is still active at match end AND has a non-zero amount of HP, then the result is a win.”

The trainer also reported new Moondrop matches with no observed Overdex result
and only one remembered faded Pokémon sprite, and proposed that a retained Team
Info Badge might overwrite counts or create a feedback loop. Keep this report
distinct from the archive/code findings; an investigation must test the hypothesis.

Additional trainer observations, summarized November 11: result labels can remain
distinguishable through their W/FF signatures; a victory jump and loss head-drop
may provide independent motion support. These additions do not alter the 15
original statements above. Their implemented/proposed boundaries are recorded in
END-11 through END-13.

## Audio and visual timing — November 11, 2026

Original trainer rule, preserved verbatim:

> audio that starts after a switch must not attach to an earlier visual effect

Apply this to Fast Move sound/recipient-effect pairing in both live inference
and Replay. Compare the effect's original captured time, the switch's source
time, and the sound's reconstructed onset. The onset is reconstructed from the
audio capture time and the accepted reference's matching/reference offsets;
recognition completion and delivery order do not say when the sound began.

| Rule | If… | Then… |
| --- | --- | --- |
| AUDIO-01 | A recipient visual effect occurs before a source-supported switch on either side, and the matched sound begins after that switch. | Reject that audio/visual pairing. Neither the attacker's nor the recipient's appearance boundary may be crossed to attach new audio to an earlier effect. Preserve the original evidence and times without creating a Fast Move from the rejected pair. |
| AUDIO-02 | Audio recognition finishes or is delivered after a switch, but its reconstructed onset and the earlier effect belong to the same pre-switch exchange. | Delayed recognition alone does not reject the evidence. Within the bounded pairing allowance, check the captured/source times, both combatants' appearances, charged-move boundaries and independent side attribution. Receipt time cannot move the sound into a different exchange. |
| AUDIO-03 | A correctly matched sound began in the same exchange as a supported impact, and only its trailing sound continues after a later switch or faint. | The ringing tail alone must not erase the supported earlier hit. Keep the original onset and impact time; the tail neither counts as a new attack nor makes a genuinely post-switch onset eligible for AUDIO-01's rejected pairing. |
| AUDIO-04 | Fast Move sound and animation rapidly repeat during a reported stutter in the same exchange. | Treat repeated effects as potentially correlated presentation evidence, not one additional use per sound or flame. Compare source-time damage, energy and cadence before admitting extra uses; retain the original observations. Independent real damage can still support uses during stutter. Proposed evidence rule from the November 13 Pixel Camerupt/Sealeo report; exact stutter onset is unverified. See the [archive review](../verification/2026-11-13-pixel-cry-stutter-review.md). |
| AUDIO-05 | One side has exactly one configured/eligible Fast Move, uniquely owned across the two scopes, and a complete global audio comparison passes the existing score and margin checks. | That move may supply strict audio support; another same-side alternative is not required. A separate eligible impact is still required for a use. | Configuration alone, missing/duplicate references, weak scores, shared ownership, or stale species context do not prove an attack. Reproduced with original Pixel Sealeo evidence; see [finishing-hit verification](../verification/2026-11-13-sealeo-finishing-hit.md). |
| AUDIO-06 — completed Replay | Preserved audio onset and recipient visual effect align within the existing source-time allowance, but publication times differ by more than the live delivery budget. | Completed Replay may recover the pair using captured clocks and unchanged side, appearance, charge and deduplication guards. | This does not extend live retention, align unrelated source times, admit audio alone, or cross a switch. Publication delay cannot create another use. |
| AUDIO-07 — completed Replay candidate | Two nonoverlapping segments of a sound reference align to one source-time occurrence while another move is audible. | Keep the segments and competing sound as possible shared-time occurrences; investigate ownership and any separately supported impact. | Multiple segments or overlapping captures are not multiple moves, and a sound is not a faint. The first low-threshold experiment matched Hidden Power incorrectly; the candidate-only matcher rejects that example, but broader calibration is still required. See [mixed-audio review](../verification/2026-11-15-incinerate-mixed-audio-review.md) and [Replay implementation](../verification/2026-11-15-mixed-audio-replay.md). |
| AUDIO-08 — completed Replay candidate | Two nonoverlapping portions of a cry reference align to the same estimated onset in preserved audio and exceed the competing-reference margin. | Show a possible cry with its original clip references and estimated onset. | The clip may start after the estimated onset. Species, side and purpose are not independently confirmed by this candidate, and it cannot by itself establish a faint. |

The source-time guard also rejects pairing across an intervening confirmed
faint or charged-move boundary. A sound beginning shortly after the visual
effect remains eligible only if the bounded alignment and all other evidence
requirements pass within the same exchange. Sound alone remains insufficient.

Implementation checked November 11: shared onset/alignment policy in
[`FastMoveUseEvidence.recipientAudioSupport`](../../app/src/main/java/com/example/overdex/battle/inference/FastMoveUseEvidence.kt),
live appearance/phase guards in
[`FastMoveUseInference.reconcileRecipientAudio`](../../app/src/main/java/com/example/overdex/battle/inference/FastMoveUseInference.kt),
and Replay guards in
[`MatchReplayModel.recoverRecipientAudioUses`](../../app/src/main/java/com/example/overdex/battle/replay/MatchReplayModel.kt).
The [live pairing tests](../../app/src/test/java/com/example/overdex/battle/inference/RecipientAudioFastMoveUseTest.kt)
cover delayed/reordered delivery, either combatant's intervening switch or
faint, charged-move boundaries and a legitimate post-impact sound tail. The
[Replay pairing tests](../../app/src/test/java/com/example/overdex/battle/replay/ReplayRecipientAudioPairTest.kt)
cover the same onset boundary in normal/reversed archive order and preserve
supported attacks before a confirmed faint. These checks are included in the
[Step 2 verification](../verification/2026-11-11-finishing-observation-windows.md#validation);
they do not establish live-device recognition accuracy.

## One-way event rules — audit November 11, 2026

These rules record what an observation permits us to conclude, and what it does
**not** establish. Unless stated otherwise, evidence must belong to the same
Match, side, combatant appearance and relevant source-time interval. An IF/THEN
does not imply its reverse. Missing evidence is not evidence of the opposite.
One observation may legitimately support several independent consumers.

Status: the code and test bodies cited below were inspected in this audit. The
latest preceding build passed 2,563 unit tests, but that is not a live accuracy
score. This documentation audit did not rerun Android tests or change app code.

### Team-loss ownership and survival

| Rule | If… | Then… | Does not establish… |
| --- | --- | --- | --- |
| TEAM-11 | An unambiguous identity interval and independent positive HP establish that a loss candidate is alive strictly after a count decrease. | Exclude that candidate from the earlier loss and recompute the current attribution. | An identity label alone or same-timestamp HP is not later survival proof. Missing HP is not death. A zero-survivor count followed by positive HP remains a contradiction, not permission to assign a loss backward. |
| TEAM-12 | Team history already resolves a loss, and a non-Fast-Move cry candidate with the same species ID occurs in the preceding five-second window. | The faint tracker may cite the cry as corroboration. | The cry does not create a count loss or classify entry, recall or faint; a cry is not required for a resolved count-based faint. |
| TEAM-13 | Two confirmed source-ordered counts in the same team history decrease by more than one, such as 3 → 1. | Retain the aggregate number of team losses over that interval; resolve owners only as independent appearance/survival evidence permits. | The count gap does not supply intermediate count observations, individual KO order, or exact earlier faint times. Do not silently reduce it to one loss or arbitrarily name the current Pokémon. |
| TEAM-14 | A count interval resolves historical faint owners after a replacement has entered. | Keep each owner's loss and source clock; preserve the living replacement's supported attacks. An aggregate loss cannot supply a fresh entry vacancy or borrow a nearby cry to time every loss. | Confirming an earlier loss does not establish that the current battlefield position just became vacant. A Replay ball-decrease check can stay closed when that exact drop resolves to the outgoing Pokémon, and the cited entry announcement and badge already independently establish the incoming appearance before the drop. |

TEAM-05 and TEAM-11 are implemented in [TeamLossResolver](../../app/src/main/java/com/example/overdex/battle/inference/TeamLossResolver.kt)
and the live/replay projections. Checks include [TeamLossResolverTest](../../app/src/test/java/com/example/overdex/battle/inference/TeamLossResolverTest.kt),
[recorded-source cases](../../app/src/test/java/com/example/overdex/battle/inference/TeamLossResolverRecordedTest.kt)
and [shuffled live delivery](../../app/src/test/java/com/example/overdex/battle/observation/RecordedLiveTeamLossHistoryTest.kt).
TEAM-12 is the [faint tracker's](../../app/src/main/java/com/example/overdex/battle/observation/OpponentPokemonFaintWitness.kt)
corroboration path, covered by [OpponentFaintTrackerTest](../../app/src/test/java/com/example/overdex/battle/observation/OpponentFaintTrackerTest.kt).
Its species-ID match is not independent acoustic side/faint classification.

For completed Replay, a single confirmed 3→2 or 2→1 loss with a known
replacement can use the [second cry onset](../../app/src/main/java/com/example/overdex/battle/replay/ReplayCountDepartureTiming.kt)
for the faint marker. Require the saved repeat witness to link two distinct
localized cries of one appearance, with living HP between them. The second
must score at least 0.59, follow the previous count and precede the loss by
at most five seconds. A mirror, competing identity, interrupted track, later
living HP or attack by that Pokémon keeps the existing timing. Preserve the
count's source time and any earlier verified empty bar or reviewed handoff.
This timing rule grants no attack credit. Standalone cry timing retains
its 0.95 threshold and its own time limits.

A confirmed opponent count loss can also **precede** the visible departure.
Stop combat for the outgoing appearance and change the ball count at the
recorded loss. If that loss cut short one unblocked player charge, a unique
matching cry within the next second can date the faint marker and the start
of the fall. Require a centered orange-only bar during that charge and a
localized cry scoring at least 0.59. Validate a linked repeat against its
entry and intervening live HP. If there was no entry cry, require distinct
orange-only captures tied to the outgoing appearance, including the count
frame. A broken repeat link cannot fall back to the single-cry rule.

A replacement, mirror, conflicting sound, fresh action, interruption or
credible surviving HP prevents the hold. Even one clean live column counts.
An uncertain centered outline after the loss cannot restore the Pokémon.
Keep the outgoing sprite only in the gap before the replacement. The brief
fall and pending-color clearance are estimates. When the live edge before
the charge agrees with the repeated orange span, the first supported pending
frame can time contact. The count and cry never apply damage a second time.
Neither supplies a new KO credit. See the [timing controls](../../app/src/test/java/com/example/overdex/battle/replay/ReplayCountDepartureTimingTest.kt)
and [recorded charge checks](../../app/src/test/java/com/example/overdex/battle/replay/RecordedPlayerChargeTest.kt).

TEAM-13 is implemented by the aggregate owner-set resolver using the second
[19:03 recording match](../verification/2026-11-11-moondrop-1903-connection-review.md)
and [aggregate regressions](../../app/src/test/java/com/example/overdex/battle/inference/TeamLossResolverAggregateTest.kt).
TEAM-14 is covered by the [live consumer tests](../../app/src/test/java/com/example/overdex/battle/observation/AggregateLiveFaintConsumersTest.kt),
[entry-side tests](../../app/src/test/java/com/example/overdex/battle/observation/AggregateFaintEntrySideTest.kt),
and [Battle Record tests](../../app/src/test/java/com/example/overdex/battle/history/BattleRecordAggregateFaintTest.kt).
See the [implementation validation](../verification/2026-11-11-aggregate-team-loss.md)
for the verified scope and remaining final-hit capture gap.

### Reader assignments and actual observations

| Rule | If… | Then… | Does not establish… |
| --- | --- | --- | --- |
| OBS-01 | An ordinary HP bar becomes unavailable and the fresh, unobscured, noncharged departure guards pass while the other ordinary bar remains visible. | Wake one bounded ball-count check for the affected side. | Missing/covered/relocated pixels are not a measured zero, recall or faint. An immediate post-charge disappearance without an ordinary baseline cannot use this particular hint. |
| OBS-02 | A resource or inactive-card reader supplies a usable fresh reading for its current assignment. | Retire that crop's assignment independently; otherwise permit attempts until its fixed deadline. | A saved crop alone is not recognition. An old queued reading cannot complete a newer assignment. Expiry is not zero or absence. An unreliable underlying reader can still falsely claim a usable reading. |
| OBS-03 | The dedicated reader accepts a replacement prompt from its bounded assignment. | Preserve the prompt/OCR and wake player resources, inactive cards and decision-timer reading. | The prompt does not name a fainted Pokémon, decrement balls, or wake opponent resources. Fragments such as “switch” are insufficient. |
| OBS-04 | The current decision-timer assignment first sees its own numeric timer and then its disappearance. | Complete that timer assignment early. | A blank initial crop or a prior assignment's disappearance cannot complete it. The timer alone does not identify shield choice versus replacement or prove a faint. |
| OBS-05 | Match End closes stat-sound attention while a finite probe was already requested in the same observation generation. | Stop new work but allow that existing probe to finish. Explicit stop, ignore or restart invalidates queued probes. | “Match ended” does not mean erase every unfinished witness; the exception does not permit new post-result probes or evidence crossing into the next attempt. |
| OBS-06 | A resource assignment obtains its first usable candidate image, captured within that assignment. | Permit one three-second confirmation tail, capped at six seconds from opening; retire the assignment after a usable confirmed count. First GO or first side identity can retry an expired, still-missing baseline once. | Scheduling feedback is not a count, switch, recall or faint. Old/future images and repeated candidates cannot extend the deadline. This resource-specific tail does not extend every reader's assignment. |
| OBS-07 | Two source-ordered independent resource images agree within six seconds, with native badge visibility and pixel guards satisfied. | Publish the stable count and both image references; a changed count retains the first capture time. | A duplicate image observation at the same capture time, distant matching images, missing badge, or single candidate cannot establish a loss. Video-derived test evidence is not automatically original archive testimony. |
| OBS-08 | A delayed ENTRY cue is strictly older than an already accepted native species-badge image from the same side and observation attempt. | Reuse that image to cover the entry's species-reading assignment, cite cue and crop, and leave other pending assignments intact. | Recognition completion time, implicit clocks, configured rosters, uncertain reads and the other side's badge cannot supply coverage. Equal/newer entry cues and faint, cry, switch and charge assignments retain their checks. This is scheduling, not a new identity or faint. |
| OBS-09 — trainer proposal, unvalidated | Frame-processing backlog approaches a measured overload threshold. | Test temporarily reducing new optional recognition work to protect HP capture and other evidence needed for the active exchange; recover normal rates when pressure subsides. | Do not discard already accepted observations or disable essential identity, switch, charged-move, audio, terminal or result evidence indiscriminately. Queue pressure is not evidence of a battle event, and reducing unrelated work cannot guarantee throughput if the HP worker itself remains too slow. |
| OBS-10 | Custody accepts an announcement while earlier observations are still being interpreted. | Record the original once and acknowledge its Timeline identity immediately. An exact, source-linked opponent banner can highlight a unique current move row with › while ordered analysis catches up. Only that analysis can confirm the move with ✓ and spend energy. | A preview supplies no battle evidence. Preserve a late banner and revisit pending exchanges at their capture times on matching identity or control evidence. Never move an old announcement onto a replacement or reopen the live display after the result. Saving waits for interpretation. |

OBS-08 is implemented in the [species coordinator](../../app/src/main/java/com/example/overdex/battle/observation/SpeciesCheckCoordinator.kt)
and covered by [recorded delayed-entry regression](../../app/src/test/java/com/example/overdex/battle/observation/RecordedDelayedEntrySpeciesTest.kt).
It skips only requests delivered after badge acceptance; cancelling already-admitted
work in the opposite delivery order remains outside this change.

Sources/checks: [departure policy](../../app/src/main/java/com/example/overdex/battle/observation/HpBarDepartureCheckPolicy.kt)
and [its negatives](../../app/src/test/java/com/example/overdex/battle/observation/HpBarDepartureCheckPolicyTest.kt);
[resource/bench gates](../../app/src/main/java/com/example/overdex/battle/observation/BattleCaptureGates.kt),
[resource tests](../../app/src/test/java/com/example/overdex/battle/observation/OpponentResourceSnapshotGateTest.kt)
and [bench tests](../../app/src/test/java/com/example/overdex/battle/observation/InactiveBenchSnapshotGateTest.kt);
[replacement reader](../../app/src/main/java/com/example/overdex/battle/observation/PersistedForcedReplacementWitness.kt)
and [routing tests](../../app/src/test/java/com/example/overdex/battle/observation/ForcedReplacementAttentionRoutingTest.kt);
[timer gate](../../app/src/main/java/com/example/overdex/battle/observation/DecisionTimerCaptureGate.kt)
and [timer tests](../../app/src/test/java/com/example/overdex/battle/observation/DecisionTimerCaptureGateTest.kt);
[stat gate](../../app/src/main/java/com/example/overdex/battle/audio/StatSoundListeningGate.kt)
and [stat-gate tests](../../app/src/test/java/com/example/overdex/battle/audio/StatSoundListeningGateTest.kt).
OBS-06/OBS-07 were implemented and covered by 61 focused tests on November 11;
see [resource confirmation verification](../verification/2026-11-11-resource-count-confirmation.md),
[two-frame confirmer](../../app/src/main/java/com/example/overdex/battle/observation/BattleResourceCountConfirmation.kt)
and [recorded count-to-faint test](../../app/src/test/java/com/example/overdex/battle/observation/RecordedResourceCountFaintTest.kt).
Future live acquisition remains unverified by these offline tests.

Do not assign every reader the same deadline clock. Resource/bench acquisition
gets an initial three seconds from receipt so delayed recognition can still
request fresh pixels. Only a usable resource candidate can earn OBS-06's single
bounded confirmation tail; cue identity/order remains source-timed. Replacement-prompt and decision
timer assignments have source-time hard deadlines. None of these scheduling
choices changes when the underlying battle event happened.

### Post-faint player choice

**Replacement timer as a second clock (candidate, December 14).** Accepted
numerals from the native decision timer can support the prompt's timing when
matched to the same replacement interval. Once the starting numeral and
one-second cadence are established for that mode, a single accepted number
bounds estimated elapsed time to one tick; the starting numeral need not be
seen in each match. Distinct frames bracketing a numeral transition can
tighten the bound to the frame gap. Scrub both directions around a readable
digit; confirm at the next observed tick and intersect compatible onset
windows. Keep conflicting reads unresolved. A blank/unreadable frame cannot
date a digit change. Without the starting numeral, ticks support elapsed
time between readings, not time since first appearance. A
prompt establishes what the game is asking; the timer does not prove the
faint, its exact time, a card choice, or the attack that caused it. Show no
numbered seconds for a save that supplies only a replacement wait.


The in-battle bench and post-faint chooser are separate layouts of the
witnessed party order. For a two-card projection, keep the order actually
seen at Team Select and exclude the active and confirmed fainted Pokémon.
The ordinary bench reads top to bottom; the post-faint chooser reads left to
right. This is an order inference, not a witness of the prompt, a card, or
a tap. Leave the position unknown when the roster or identity is ambiguous.
Do not assign a side to a single choice.

The [saved Moondrop reference](../../app/src/main/assets/battle_samples/moondrop-20261110-14-switchinanewpokemon.jpg)
shows a two-card chooser. In the December 8 opening-order recording
(`Moondrop-2026-12-08_10-29-10-Nj0sgR.mp4`), Camerupt (CP 1486) is
top and Gourgeist (CP 1481) bottom at 1:20. After Turtonator departs,
Camerupt is left and Gourgeist right at 1:32. In match `29cbd1ed`,
the trainer saw Turtonator above Camerupt after Gourgeist entered from the lower
card. At 13:26:36 Central, after Gourgeist fainted, the native screenshot
shows Turtonator left and Camerupt right. The two other December 8 chooser
screenshots (13:22:36 and 13:24:55 Central) show Turtonator left and
Gourgeist right after Camerupt fainted. The three archived matches lack a
published replacement-prompt article despite screenshot evidence.

The wider saved native crops in match `f2cd92ea` distinguish two competing
bench rules. With the witnessed party Turtonator/Camerupt/Gourgeist, the
crop at GO+33.819 shows Turtonator above Camerupt while Gourgeist is active.
After Gourgeist switches out for Camerupt at GO+64.791, the crop at GO+67.004
shows Turtonator still on top and Gourgeist below. The outgoing Pokémon
neither inherits the vacated row nor always jumps to the top.

**Selection animation (candidate evidence).** In that same recording,
around 1:33.0–1:33.1, the left Camerupt card shrinks while the right
Gourgeist card stays the same size. Camerupt disappears first, and the
remaining card recenters. The later Camerupt send-in corroborates the
choice for this match. Compare a card's size against its own earlier
frames and its neighbor before the whole dialog moves. A panel-wide
dismissal or the remaining card's recentering is not a selection. Preserve
the individual response and later appearance separately; animation alone
does not prove a physical tap rather than another selection mechanism.


The existing OBS-03 witness reads only the prompt text. It does not attest to
either choice card, a tap, or which Pokémon entered. If choice-card testimony
is added, preserve the two visible positions and their own evidence separately
from the prompt and the subsequent confirmed active appearance.

### Player bench HP ownership

If two source-timed images in the same bench-card assignment show a native card
with the same exact CP and that CP uniquely matches a member of the selected
three-card roster, record the HP under that owned Pokémon and cite both images
and the roster entry. The screen row records where the card appeared. Legacy
row-only observations and cards with unresolved ownership cannot establish that
a particular Pokémon survived. A verified positive bench reading after a 3-to-2
ball drop can exclude its owner from that loss when the team still has two balls.
It supplies no active appearance, damage tick, or individual faint time.

### Trainer-proposed Replay faint-time estimate

When a faint is resolved but its frame is missing, the Replay KO marker shows the interval
from the last supported living HP for that appearance (or its preceding verified team count)
to the first evidence establishing the loss. Displayed bounds round outward. With only an
upper bound, show “KO by”. A measured zero-HP frame can supply the upper bound.
A confirmed faint cry and a trainer's timestamp each get their own label. The animation's seek point supplies neither bound nor KO credit.

The trainer proposes placing a clearly labeled estimated Replay faint near the
end of the last supported move or charge sequence, even when a faint itself is
only a plausible hypothesis. Keep that hypothesis separate from an independently
established faint whose exact time is missing. A guessed faint or time, an inferred faint and a
directly witnessed faint should be visually distinguishable, for example by an
indicator on the CRT. Preserve the original event clocks and evidence; an
estimated time must never become a witnessed timestamp, a confirmed loss, or
establish the move's KO credit by itself. Fast Move start versus impact, queued damage, QTE/shield
delays, switches, competing attacks and missing observations can move the true
faint away from a simple move-start-plus-duration formula. This is a proposal,
not an implemented or validated attribution or Replay rule.

### Unnamed opponent faints in completed Replay

A verified single-step native opponent ball-count drop can record an unnamed
loss in Replay when no independently named faint already accounts for that
interval. The count brackets the loss; it does not time the hit or select an
outgoing species. Do not split a skipped count into invented event times.
For the independently verified last opponent, nearby ordinary red and
verified empty readings of the same HP bar can also establish an unnamed
faint. A switch boundary, later positive HP, contradictory result or unresolved
bar must not be treated as verified depletion. A win alone proves no faint.
These markers do not change the archived Timeline, active species, or KO credit.

### Final attack credit at match save

A win or loss establishes the result, not a faint. Match save may infer a
finishing attack only when a faint is already recorded or separately supported
by a qualified departure cry from the independently established last teammate.
Compare opposing Fast and Charged Move uses by source time. Preserve the
original faint and evidence clocks; a result and last attack do not by
themselves establish a faint, concession, or KO. Predicted Replay attacks are
ineligible.

One remaining Poké Ball and a result can trigger a bounded look back through
original game audio. Use the last valid native count for the recipient within
the exchange. Retain a zero reading for inspection and keep the last valid
count eligible for the cry check (TEAM-04). Distinct portions of the
recipient's departure cry must agree on one onset after the attack, including
across adjacent clips. The cry supplies the inferred faint clock.

For a known Fast Move, a source-timed departure cry or verified empty HP
frame more than twice the move's duration after the attack rules out that
occurrence at match save. An attack exactly at the cutoff stays eligible.
Use an independently recovered later performance when it falls within the
window. A count-based faint time gives an upper bound. When the cutoff rules
out an attack, keep the faint and its own witnesses with the cause open.

A complete living bar after the proposed faint, verified on the same tracked
recipient appearance, vetoes the fallback credit. In an old save, append a
withdrawal with the counterevidence in the reviewed copy; do not edit the
original Articles or change the result. A different appearance, unresolved
bar, or HP visible during a Charged Move's windup does not prove survival of
the proposed hit. Compare Moondrop Dec 5 08:18 (Morpeko lives after Incinerate),
Dec 5 08:03 (Cradily's cry-backed fallback), and Dec 4 18:11 (independently
credited Rock Tomb finish eligible for early Replay).

When a saved faint cites a localized cry, Replay groups a partial reading
with that faint on the LCD if the side, species, cry reference and original
audio clip agree, and the estimated onsets agree within 5 ms. The faint keeps
the source clips and its existing KO credit. An earlier entrance remains a
separate occurrence. The November 28 4:38 Moondrop regression checks both cries.

### Trainer convention: last witnessed attack credit

Once the final faint is independently established, Replay should credit the
last witnessed opposing attack against that active recipient when stronger
finishing evidence is absent. The attacker must already be identified.
Ignore decorative attacks, outright blocks, and attacks on an earlier
recipient. If verified living HP from the named recipient appears after a
candidate's reception and before its faint, exclude that occurrence as
nonlethal. HP seen before reception can still be removed by that attack.
If the opening width cannot verify the later bar, a native tick and co-timed
positive fill, corroborated by the same fill and compatible geometry on two
later frames of that appearance, can establish survival for this fallback.
Label the fallback as last-witnessed credit. It does not establish
a missing faint, the attack's finishing impact time, or measured zero HP.
A trainer can separately record a witnessed finish that the archive missed.

### Terminal KO credit when the move is unknown

When independent source evidence establishes a faint, a native count of one
Poké Ball identifies the last Pokémon, and one opposing appearance is known
throughout the supported faint window, completed Replay can credit that Pokémon
even without a cry. The existing move-level and recorded credit paths take
precedence. Credit cites the appearance and the faint evidence and leaves the
move and reception time unknown. It supplies no attack animation.

For a verified red-to-empty faint, the live timeline can save owner-only
credit before Replay opens. The one-ball badge and a single opposing appearance
throughout the last red to first empty interval support the owner. The saved
decision references the faint and empty frame. Replay labels the move unknown
and displays the faint without a projectile or a measured attack time.

A contradictory result, a recipient replacement, an established concession,
a connection interruption in the window, or a withdrawn decision blocks this
fallback. An unresolved or changing opposing appearance leaves ownership open.
An independently linked hit already in flight keeps the performer established
at the attack's source time. When that Pokémon switches before impact, a
recipient's terminal damage tick cited by the Fast Move, or a complete charged
impact linked to the performed charge, can carry that ownership through the
switch. The recipient must still be the same appearance. A competing attack
from the incoming Pokémon leaves the finishing move unresolved. The projectile
can land while the replacement is on screen. A win alone establishes the match result.

If a saved match-end charged KO cites the announcement as its only time, Replay
can use the linked charge's completed impact to place the landing and faint
marker. Require the same recipient appearance at the announcement and impact
and a uniquely owned, unblocked charge. Keep the saved time and leave measured
reception open. In the November 28 10:52 PM Moondrop loss, a fresh Pangoro
badge resolved the identity check before Donphan's Trailblaze impact.

### Save the opposing Pokémon at a confirmed final cry

If a confirmed final departure cry establishes a faint and the source-time
active appearance identifies the opposing Pokémon, save that Pokémon's KO
credit against the existing faint before Replay opens. Use a supported move
when the finishing occurrence is established. If the move is unresolved,
store the owner and the cry reference with the move marked unknown. Replay
can display that owner without creating an attack animation or a damage time.
Later move evidence can revise the same credit without adding a second faint.
A result label or a concession alone does not establish a KO. For an
independently established player concession, show the active player Pokémon
at the surrender prompt when its identity is known.

After completed review resolves a final departure from retained audio,
credit the known opposing appearance even when the exact attack is unresolved.
When two side-scoped comparisons locate the same known Fast Move at a
separate offset from the other side's sound, a nearby damage-colored bar
and the confirmed departure can support that occurrence. Keep the landing
estimated from move duration and use the cry for the faint time. Do not
interpret unresolved HP columns as measured zero. A stronger existing
attack claim, later living HP, or a change of appearance blocks this fallback.

### Missing final Fast Move tick in completed Replay

If the active last opponent has a distinct departure cry, compare its last surviving whole bar and the subsequent recipient response with the side and duration of the attacker’s supported Fast Moves. In Moondrop archive `9489a918`, Golbat's last linked Wing Attack tick at GO+83.339 s left Vaporeon alive. The next expected landing at +84.339 s overlaps a changed whole bar at +84.289 s. Vaporeon's separate cry occurs at +85.255 s. Replay can credit that next Wing Attack as inferred when the previous linked hits dealt enough damage to finish the remaining HP. One unresolved bar column remains, and the next beat is a prediction. Preserve those facts when displaying the inferred landing.

Use the retained VS opponent label to identify the battle mode when available. In Team Leader and Rocket encounters a shield choice can shorten the opponent's charged sequence. Across modes, a missing announcement or an interval shorter than 9.5 s cannot exclude an already-started charge. Compare actual preparation, shield, announcement and reception times. A living return, a later surviving column, competing damage, or a capture gap covering a plausible alternative can leave the finishing occurrence open. For a missing tick, exclude a Fast Move when the interval from the last supported attack to the faint exceeds twice the recorded move duration. Equality remains eligible. Inferred beats cannot reset that clock. A late ball-count reading alone gives an upper bound on the faint time. Preserve the changed whole-bar frame and the distinct cry as separate sources, and leave the measured reception time unknown.

### Pixels, moves and energy

| Rule | If… | Then… | Does not establish… |
| --- | --- | --- | --- |
| VIS-01 | Charged-phase context and two qualifying normal two-bar frames establish the camera's return. | Open one fixed three-second watch of new recipient pixels, even if a later HP outline is missing. | An old anchor supplies a sampling location, not a fresh HP value. One return frame is insufficient; repeated cues cannot extend the window, and appearance/size/lifecycle changes invalidate it. |
| VIS-02 | A bounded assignment preserves actual terminal-region frames. | Retain the images and a neutral sequence summary with their capture times. | This is not automatic shrink, disappearance, recall, send-out or faint recognition. Failed/obscured samples are not absent-sprite observations; living recalls, camera scaling and Shadow aura remain alternatives. |
| VIS-03 — final charged-KO path required | After a witnessed charged hit, the HP bar disappears as the recipient shrinks, with the opponent trainer extending a hand. | Preserve the ordered sequence as a departure candidate for a bounded resource/result check; combine independent terminal evidence when resolving a KO. The final charged-KO recognition path must work without an empty-HP-outline observation or a final native zero-ball frame. | An orange damage trail is not a measured surviving HP amount. Shrinkage, bar disappearance or the hand alone also occur around recalls/camera changes and cannot independently establish a faint or its owner. A subsequent win by itself does not distinguish elimination from concession. |
| VIS-04 | The dedicated player-QTE reader accepts a grade from a current, source-timed crop. | It may request a bounded watch of the opponent receiving territory before delayed move-used testimony arrives. | A grade is progress, not QTE completion, impact, damage or faint. Repeated grades cannot renew the same phase budget; later opponent moves and newer appearances cannot inherit its ownership. |
| VIS-05 — classifier acceptance constraint | A visual tracker loses feature correspondence or cannot separate subject motion from camera/background movement. | Report the visual sequence as unavailable or interrupted, preserving the frames and source clocks. | Lost tracking is not an observed disappearance, zero HP, recall or faint. The offline terminal-motion prototype fails on both real KOs and living recall/camera controls. |
| VIS-06 — recorded counterexample | A shrinking Pokémon still has independently readable positive HP in its own native bar. | Preserve that positive measurement and keep a living recall among the possible explanations. A later unreadable/fading bar remains unknown. | Shrinkage or a trainer holding a ball cannot retroactively convert positive HP to zero or supply a faint clock. Positive HP before a later hit also cannot prove survival through that later hit. |
| VIS-07 — candidate-reader constraint | An image contains a spatial cluster of bright particles with cool halos. | Preserve its source time and geometry as a possible visual component of a later, owned sequence assessment. | Particles alone do not identify a faint, receiving side, or depletion. QTE, shields, entry effects, pointer rings and ordinary attacks produce competing candidates; missed particles do not prove survival. Sparse retained images do not guarantee coverage of the brief signal. |
| VIS-08 — final charged collapse plus result | A known last recipient has a source-ordered particle/flash contraction-and-clear sequence, or the separately visibility-checked player appearance sequence, after an independently attributed opposing charged use, followed by the matching result, without intervening play or conflicting evidence. A fully named move or CHARGE-06's qualified partial announcement can establish the charge. | Infer that recipient's terminal KO at the sequence clear clock; use the same revisable conclusion in live state and Replay and allow an inferred depleted HP endpoint. An empty HP outline and native zero-ball frame are not prerequisites. | QTE-before-hit, result alone, missing pixels, an unresolved owner, a switch, positive receiving HP, another charge phase or later independent survival must not become a final KO. Do not invent measured zero HP, intermediate damage, ball counts, move names or energy costs. |
| HP-ROLLBACK-01 — pending damage | A's Fast Move leaves orange on B's whole bar. Track whether A survives B's response and whether B's live fill settles or returns. | If B's Charged Move knocks out A and corroborated readings show B's earlier HP returning on the same appearance, preserve both the pending damage and the restoration. | Orange alone cannot establish a settled loss, its timing or KO credit. Survival until the next attack is a proposed condition for both Charged Move interruptions and Fast Move trades. |
| TEAM-LAST-01 — three-member team | The game badge shows one conscious Pokémon, and the active identity is established. | The two other slots have fainted by that badge time. A later verified living appearance can help identify which teammate survived an earlier drop. | The count establishes team state. It does not supply individual hit times or moves. Keep unnamed slots anonymous. |
| VIS-09 — recorded appearance counterexample | A previously supported foreground color contracts or disappears while bright attack pixels replace it, even with a stable background. | Treat the original appearance as obscured until independent visibility returns. Preserve the source frames and the competing explanation. | Color loss is not body shrinkage or departure. A foreground territory is not automatic player ownership during charge-camera movement. The living Quagsire Brutal Swing sequence demonstrates both limits. |
| VIS-10 — proposed charged-hit departure | A correctly sided, identified recipient is independently observed receiving a charged attack, then a different Pokémon is confirmed on that same side within the same uninterrupted battle. | Keep faint and voluntary switch as competing explanations for the departure; use independent, source-timed count, replacement, HP, shield and later-appearance evidence to resolve them. | An HP bar visible during the attack is not proof the charged attack caused a faint. No witnessed Fast Move does not prove no Fast Move occurred or was pending. A shielded attack, delayed evidence, missed transitions, identity ambiguity or replay glitches prevent attributing the departure or a KO to that charge without corroboration. |
| VIS-11 — departure burst | A source-timed sequence at the departing Pokémon’s position shows particles, a localized flash, contraction and clearance. | Cite it as supporting departure evidence alongside the team count, identity and other witnesses. A surviving recall can produce the same cue. | A single white frame or an obscured crop leaves the cue unresolved. The burst supplies neither the identity of the attack nor a measured damage time. |
| VIS-12 — player near-white core | A sided incoming charged impact, newly low live HP, or an eligible orange damage-color episode opens bounded player-side attention. A localized bright patch near the fighter’s feet within the calibrated player receiving territory has a near-white disk (15 px radius at a 544 px reference width, scaled with source width; each RGB channel at least 245 for at least 90% of the disk). | Retain the source-timed disk fraction. Repeated near-white samples followed by readable clearance may support the existing corroboration check for a final charged KO with independent last-fighter, charge and loss evidence. A confirmed later player attack, native shield decrement, or resolved new appearance retires this extra scan until a fresh cue; older evidence remains in custody. | The flash is not faint, a zero HP reading, or attack credit. A switch, shield, attack or entry can produce lookalike light. Opening a check for an empty bar is not a confirmed switch. The 544×1136 Gourgeist clip supports the threshold as a positive example; this is not device validation or a measured false-positive rate. |
| VIS-13 — trainer proposal, player departure confidence | A sustained player-side white burst clears at the already identified active fighter’s position. Either independent team evidence establishes that no other teammate has HP remaining, or a separately localized cry belongs to that same departing appearance. | If there is nobody left to switch to, infer a faint from the verified departure without waiting for a cry, a named move, or the loss screen. An independently matched departing cry plus the burst supports a high-confidence but revisable faint inference; preserve both source clocks. | Unknown bench HP is not proof that the bench is depleted. A cry could be an entrance or belong to the opponent; a supported living switch, shield-only effect, later survival on the same appearance, or concession evidence can defeat the inference. No manufactured zero-HP reading, hit time, result, or move credit. Proposed, not wired into runtime. |
| VIS-14 — visual-first burst tracking, trainer proposal | During eligible battle play, repeatedly measure near-white pixel count and fraction at each side's calibrated fighter position. Group overlapping readings into a single source-timed burst and revise the assessment as readable before/after frames, team counts or cries arrive. | Give the localized visual sequence first weight for side and time. Use empty territory followed by a settled fighter to support entrance; use a known active fighter followed by collapse and readable clearance to support departure. A distinct independently matched cry aligned to that same burst and appearance strongly confirms the fighter's identity; once the sequence and context establish entrance or faint, show that event in Replay with both sources cited. | Multiple frames are evidence of one burst, not multiple events or independent witnesses. Unreadable frames are unknown, not empty. Coincidence of cry and white pixels alone does not establish direction or rule out a living recall, mirrored cry, shield, attack effect or result transition. Keep native team counts separate from inferred losses, withdraw a candidate contradicted by later survival, and do not infer the move or classify concession from the burst. Proposed; threshold and capture cadence require recorded validation for both sides. |
| VIS-14a — matched burst and cry, ordinary faint proposal | A side-localized white frame and aligned cry belong to the same species and established active appearance. An earlier, distinct cry has already been heard for that fighter; after the new cue, its own card appears in the inactive position with reliably measured zero HP. | Infer one faint of that appearance and cite the earlier cry, new cue, and zero-HP card. The card time is an upper bound, not the damage time. | A cached card, unreadable HP, positive HP, wrong card, or repeated pieces of the same cry do not qualify. This supports the faint, not an exact finishing move. |
| VIS-14b — matched burst and cry, final faint proposal | Evaluate a matched cue for the established active fighter using the earlier distinct cry, subsequent battle activity, last-active context and the result screen. A cue that is independently qualified as a departure followed by the matching result can establish the final faint without a replacement card or measured zero. | Accumulate terminal support as it arrives. Continued trustworthy capture with no further cries, bursts, HP changes, shield changes or combat can support the terminal reading. Preserve a bounded time and any uncertainty; concession identification is separate. | A repeat cry alone, no retained samples, or a result alone does not prove a final faint. Unreadable or missing streams do not prove there was no activity. An unrelated or generic cue that could accompany a living exchange or a cut to results stays unresolved. |
| VIS-14c — matched burst and cry, entrance proposal | After the cue, a fresh Team Info read continues to identify the species as active; its specific inactive slot is readable and no longer shows that card; a positive HP measurement is tied to that appearance; or the fighter is witnessed performing a Fast or Charged Move. | Use fresh, owned follow-through to establish the fighter is active after the cue. If this is a new appearance, classify entrance; if the same appearance was already active, consider survival or a lookalike burst instead of forcing a new entrance. | A stale badge, a hidden or unreadable card panel, side-only HP, or an unowned/inferred move cannot establish entrance. Measured survival contradicts a faint of that same appearance at the cue. Proposed; validate independently on real recordings. |

For match-wide VIS-14 tracking, associate the candidate with a side and a specific continuous active appearance, not a species total. Reconcile the association as source-timed testimony arrives. The visual sequence can locate a side and a time even when a cry is missing; a cry can corroborate identity without deciding the effect’s purpose. Do not force one signal to imply the other. Count at most one occurrence per burst; a later return of the same species may be a different appearance. Keep a burst unclassified when the pre/post evidence is ambiguous. This is a proposed extension, not a second Timeline or a change to live recognition.

A bounded VIS-14b Replay path is covered by the [1605 recorded control](../verification/2026-11-30-replay-burst-faint.md). It uses a localized collapse with readable clearance, repeat cry, established low-HP appearance and result without requiring any finishing attack Article. The broader live capture, inactive-card and entrance rules remain proposals.

**Replay collapse timing.** When an accepted VIS-14 faint includes a first
collapse sample and a readable clear frame for the same appearance, fit that
sprite's fall and fade between those samples. Seeking samples the same interval.
The faint marker, measured HP, resource counts, and finishing credit keep their
own evidence and clocks. A flash without a qualified collapse and clear frame
does not supply an animation interval.

A separate [Moonblast Replay case](../verification/2026-11-30-moonblast-departure-regression.md) covers a last-player charged exchange with no resolved departure cry. A retained side-local particle crop, established last appearance, earlier living low bar, charged damage-color response, and the corresponding loss together permit a bounded Replay faint and a separately supported named charge. A flash, result, or unreadable bar alone does not qualify. This path is not implemented for live inference or generalized to entrances, ordinary KOs, or both sides.

VIS-05 and VIS-06 have an [offline motion and native-HP study](../verification/2026-11-11-terminal-motion-feasibility.md).
Its tested tracker is not connected to runtime faint inference. The living-recall
pixel regressions preserve positive red HP and reject a fabricated empty bar.
VIS-07 is supported by an [offline five-recording study](../verification/2026-11-12-terminal-particle-feasibility.md).
Its [Kotlin measurement primitive](../verification/2026-11-12-terminal-particle-reader.md)
has recorded-image regressions and a standalone phone cost check. Its
[live observation path](../verification/2026-11-12-terminal-particle-live-observation.md)
now records bounded, source-timed measurements independently of sparse PNGs;
particle observations alone remain insufficient. The compound VIS-08 path is now
implemented with [recorded regressions](../verification/2026-11-12-terminal-charged-ko.md);
fresh live KO acceptance remains unfinished.

VIS-09 comes from the [player appearance experiment](../verification/2026-11-12-player-appearance-contraction.md).
The [bounded Android measurement](../verification/2026-11-12-player-appearance-reader.md)
now supplies a player-side candidate to the same compound VIS-08 resolver. The
living Gourgeist switch still passes the visual test, so appearance alone must
never be published as a faint. Brightness guards cover the reviewed Quagsire
counterexample; they are not general-purpose occlusion or sprite segmentation.

The [five-recording Fast Move appearance comparison](../verification/2026-11-12-fast-terminal-appearance.md)
adds recorded counterexamples for narrower hue/brightness supports: a shield,
QTE, ordinary attacks, entry and charge-camera effects can remove a selected
color while the Pokémon remains visible. If a color patch disappears, preserve
that measurement but do not equate it with disappearance of the whole body.
The experimental variant recovers one missed final Fast Move departure but is
not connected to production inference; its false candidates remain checks for
any replacement reader.

VIS-04 is conditionally implemented as raw-image scheduling in the working
tree, with focused/full tests and the debug build passing. The Pixel 4 build is
installed and launch-verified; actual live-match coverage remains pending.
The dedicated accepted player-QTE cue may open one source-timed 8.5-second
opponent-region budget, with attempts at least 250 ms apart and at most 34.
Recognition delay uses only the remaining budget. HP preparation failure does
not disable this independent image assignment. Repeated grades, delayed Used,
and return cues cannot replenish it; an incoming phase, newer appearance or
valid dimension/lifecycle boundary retires it. Ordinary capture remains capped
at 30 attempts. This implements neither a faint reader nor damage inference,
and actual sampling rate/storage/CPU cost remains unproven. See the
[implementation and acceptance record](../verification/2026-11-11-qte-terminal-coverage.md).

A November 11 audit of six archives found eleven usable
grade-to-used source pairs: the gap ranged from 1.677 to 5.146 seconds. Native
grade recognition preceded the used-move source in ten pairs, while typed
used-move publication missed the existing three-second capture deadline in ten.
These sparse archived readings are not universal animation timing. One player
NICE followed much later by opponent Carbink's Rock Slide was excluded because
an incoming-attack phase intervened. See the [timing report](/home/sean/overdex-device-backups/2026-11-11-moondrop-2113-review/qte-terminal-capture-timing-analysis.md)
and its companion JSON for exact source clocks and archive provenance. The
experiment retains original capture deadlines and measures actual sampling gaps;
it cannot claim missing frames were observed or use HP preparation failure to
discard independent raw-image attention.

VIS-03 is a proposed automatic sequence reader, supported by manual review of
the user's November 11 21:13 Moondrop recording: Camerupt's final Rock Tomb
against Cramorant. The recording shows green fill, then an orange-only remainder,
then fading/shrinkage/departure; it is video evidence, not an original live zero-HP
measurement. Frame-by-frame review finds the native badges/HP absent at video
180.023 s, before conspicuous faint particles at 180.551 s, with no observed
native zero-ball frame. The opponent-only badge reappearing afterward is
potentially Overdex's cached badge image and cannot supply independent count or
faint evidence. This supports a bounded departure investigation, not an
implemented hand/faint classifier or a promise that count reacquisition will
recover every final KO. Existing individual capture guards are unchanged. See
the [recording review](../verification/2026-11-11-moondrop-2113-review.md) and
[native badge visibility review](../verification/2026-11-11-final-native-badge-visibility.md).

**Trainer-animation scope, November 15.** Blanche's hand and Poké Ball appear
in the saved Moondrop hand region during the reviewed Vaporeon departure. An
eligible frame-local opponent missing-bar hint now requests at most four raw
hand crops within three seconds. The hint does not prove that a Pokémon left;
the crops are not a hand-gesture, switch, or faint classification. Trainer
reports that leaders, Rocket opponents and player poses may use different
animations; that remains to be checked against separate examples. Living
recalls, entrances, camera changes, and obscured regions are required controls
before using a gesture as supporting evidence.

Trainer clarification, November 12: “we dont get to see an empty hp bar for the
final ko if it is a charge move.” This is a recognition requirement: do not make
an empty-outline frame a prerequisite for that finish, or describe the whole
problem as missed empty-frame capture. The reviewed Cramorant recording directly
supports the no-empty case; it does not establish that every device or animation
version must hide the outline. HP-06 remains a separate sufficient-evidence path
for normal-field red-to-empty observations. A terminal sequence may support an
inferred depletion endpoint when qualified; it must not invent an observed empty
frame, an exact intermediate damage trace, or an unobserved Fast Move.

| Rule | If… | Then… | Does not establish… |
| --- | --- | --- | --- |
| MOVE-01 | Configuration, references or accepted evidence identifies a Pokémon's Fast Move. | Retain its identity and basis to interpret separately supported uses. Use the configured card for the initial player move. Once measured timing corroborates it, keep that name through the appearance. A switch or faint requires checking the next appearance. If multiple cards match the species, use the identified slot. | Learning the move is not another attack or an energy gain. A legal move list is not proof of use. |
| MOVE-02 | Independent impact evidence establishes a Fast Move use with appearance and phase guards satisfied. | Preserve the occurrence even if unnamed. An eligible identity learned later for the same historical appearance can support generated energy at the original use time. | The hit does not identify its move. A higher-energy tie-break is not measured fact; the replacement's move cannot label an earlier actor's use. Generated energy is not automatically exact remaining energy. |
| MOVE-02a | The strip above the opponent’s tracked HP bar shows “Super effective” or “Not very effective” in ordinary play. Both appearances still match the source frame. | Compare the player’s eligible Fast Moves against the possible defender typings. Recheck measured cadence if several moves fit. A later charge or result can arrive before the OCR reading without invalidating the earlier frame. | Exclude charge and impact text, post-result frames and stale appearances. A blank does not mean neutral damage. The message alone adds no hit. Preserve competing move identities. |
| MOVE-02b | More than one legal Fast Move still fits the evidence. | Keep configured and established moves first. A supported audio favorite outranks an energy guess. In completed review, two distinct, nonoverlapping comparisons aligned to separate measured HP losses can favor one name on that appearance. With no audio preference, assume the single highest energy gain only when all remaining moves share a type and duration and have distinct names. | Preserve alternatives. Equal energy leaves the choice open. A preference can label an existing event or change a forecast. It cannot create a hit, certify the move, grant measured energy or establish a KO. |
| MOVE-03 | Complementary HP, border and independently paired audio/visual evidence describes the same occurrence in the same appearance/phase. | Count one use and retain the separate supporting Articles, in either delivery order. | Every recognition result is not a new attack. A second distinct measured loss or a hit against a replacement must not be swallowed into the first. |
| HP-01 | A partial fill loses its classified color, but the next pixels do not visibly form depleted interior or an orange damage trail. | Leave that frame's HP unreadable. | Bright/white attack effects are not missing HP. Do not bridge the obscured portion or estimate its amount from color or move damage. |
| HP-02 | An isolated nonzero HP reading is contradicted by three distinct, nearby, stable higher readings of the same geometry and identity, without any intervening or co-timed ownership/charge boundary. | Replay may exclude the contradicted fill and its derived damage while retaining the original Articles. | One higher reading, a distant sample, a new appearance, or a single terminal zero does not satisfy this rule. Independent attack/pulse evidence in that frame is not disproved by a wrong fill. |
| HP-03 | A fresh ordinary low-HP location is independently confirmed red. | Track fresh pixels within one fixed three-second burst, allowing the small vertical movement of a shrinking Pokémon's bar. A complete visible empty outline may produce one zero. | Missing/obscured frames never mean zero or renew the burst. Appearance, screen-size and lifecycle boundaries invalidate it; the entire sampled region must be unobscured by Overdex overlays. Large charge-camera relocation requires its separate acquisition reader. |
| HP-04 | Native-resolution evidence shows a remaining colored HP sliver, even when a thumbnail looks empty. | Preserve it as nonzero evidence and retain the distinction between low HP and verified depletion. | Downsampling, an expected finishing hit, or an apparently empty thumbnail cannot establish zero HP or a faint. |
| HP-05 | A confirmed identity boundary is older than already measured normal HP on the same side, or arrives while those newer pixels are being measured. | Retain eligible post-boundary geometry for charged-HP preparation, using its original capture time and unchanged freshness/deadline limits. | Geometry at/before the boundary, another side, centered camera pixels, stale geometry, or work crossing a hard reset/resize is ineligible. A retained reference is not a charged damage measurement, zero HP or a faint; ordinary HP publication keeps its independent ownership guard. |
| HP-06 — live and completed Replay | A trusted normal-field reader measures RED then a complete EMPTY outline within the fixed terminal window, with compatible geometry, frame dimensions, and unambiguous side-located identity. | Publish or reconstruct that actor's KO at the empty frame's capture time, citing the identity, red and empty observations. One empty frame is sufficient. | A numeric zero without the EMPTY classification, vanished pixels, expected damage, a cry, or a centered charge-camera bar is insufficient. This does not create a move, ball count or match result. Switches/entries and charge transitions cannot carry an old red anchor forward. |
| HP-07 — live and completed Replay | A fresh independent badge after an empty reading re-identifies the same Pokémon, with subsequent positive HP. | Retract the current HP faint, restore eligible live identity/move tracking and opponent HUD/energy, and exclude contradicted zero values and their co-timed zero damage ticks from Replay HP. Retain raw observations and correction evidence. | A repeated name without HP is not survival proof. Positive HP with only the old name may belong to an unidentified replacement. Another actor's HP or an ambiguous identity cannot revive the fainted actor. |
| HP-08 | A live faint was inferred from verified HP, or a later count corroborates that same actor's KO. | Keep the HP inference revisable; reconcile presentation by actor and source time. Keep independent audio available, and require separate support for roster-slot retirement or assigning an unsided entry. Corroboration must not pause a replacement or count a second KO. | A faint inference is not an independent Poké Ball measurement, permanent roster disqualification, entry-side proof, or permission to stop listening after tallying five inference events. |
| HP-09 | During a source-timed, recipient-owned charged-impact window, the recipient’s ordinary HP region touches or overlaps the charged-impact region. | Read their combined territory from the same captured frame and measure one complete outline and interior; retain the recipient, phase cues and source time. | An empty portion is not zero HP. Do not add crop percentages, stitch different capture times, include the other side’s territory, bridge disjoint boxes, extend the watch, or infer a faint from missing/clipped pixels. |
| HP-09a — camera return | After a source-timed charge cue, the ordinary reader misses the pair and a bounded search finds two successive frames with complete, visibly living outlines in normal player/opponent positions and freshly settled HP on at least one side. Geometry is stable and neither appearance changed. | Hand the freshly measured geometry back to the ordinary tracker, preserving the current appearances and source times. Publish only independently settled HP, not a value from the supporting outline. Use that first return as the ordinary Fast Move baseline, not a hit. If there was no viable close-up reference, the separate full-bar pair can still reacquire both sides. | A lone, covered, centered, clipped or empty outline cannot establish this handoff. Do not copy HP across frames, merge partial values, infer a hit from a camera jump, or apply a geometry hint across a switch, faint, resize or reset. |
| HP-09b — incoming camera pan | During an opponent charge, a centered bar can still belong to the attacker. A recent simultaneous ordinary pair has different HP edges and the centered fill matches the opponent's prior HP while differing from the player's, in either HP ordering. | Keep those pixels unassigned and continue searching for the recipient. Follow a confirmed defender outline as orange clears. For older saves require independent contradiction from the same appearances, either a separate recipient outline in that phase or the two ordinary bars returning. | Similar HP, a lone percentage, a missing frame or a switch cannot establish a correction. Protect live slivers. Orange alone cannot establish zero or a faint. When a single unblocked charge explains a verified decrease across a gap, Replay may align it to the projected landing once. Keep the measurement at its original time and mark the earlier display as estimated. |
| HP-09c — charged impact timing in completed Replay | A named, unblocked, nonlethal charge has a verified recipient. The centered whole bar shows live fill plus pending orange reaching the earlier HP edge. A later reading without orange confirms the live edge on the same appearance. | Align projectile contact and the displayed decrease once at the first supported mixed bar. Estimate orange disappearance halfway between the last orange frame and the first corroborating clear frame. Keep the original readings and their times. Mark the intervening display as estimated. | Orange disappearance does not date settlement or imply another hit. Leave existing timing alone for a contradictory bar, a competing hit, a handoff, a block or a finishing move. Preserve a single live column. |
| HP-09d — estimating a missing incoming impact | HP-09c lacks a measured mixed profile for a named, unblocked, nonlethal hit. The same player appearance has two settled whole bars with matching numeric readings. Between them, a complete centered impact crop and a second independent strip show the same live edge and a shrinking orange band. | Estimate contact at the previous live edge and clearance at zero orange using the measured shrink rate. Bound each extrapolation by one sample interval and keep both within release and the settled return. Mark timing as estimated and preserve both crop times. Use the later measured HP once. | A clipped second strip can refine timing only. Never derive an owner, faint, zero HP, or another attack from it. Discard the estimate on a handoff, interruption, competing hit, reversal, duplicated image, or inconsistent geometry. |
| HP-09e — pending impact before a known player faint | A named, unblocked incoming charge with no shields remaining has two centered, whole player profiles tied to the status crop. Coherent orange with zero live columns matches the player's earlier HP edge and differs from the opponent's in the same ordinary frame. The next profile and simultaneous numeric reading show empty, and that frame independently anchors the existing faint. | Show projectile contact and pending damage together at the orange frame. Keep that HP display provisional through the gap. Clear orange by the confirmed empty frame without starting a second decrease. The December 21 Pixel draw exercises this in `RecordedSurfTimingTest`. | Orange cannot create or move the faint, settle damage, or award credit. A surviving column, competing edge, interruption, changed appearance, or missing empty proof prevents this timing refinement. The exact instant orange disappeared between frames remains unknown. |
| HP-09f — outgoing impact in a saved close-up | CHARGE-01e identifies one unblocked player charge against the same opponent. A saved full-width centered HP bar has both rails and caps, a consistent orange segment and an independently corroborated edge. | For a surviving opponent, use the first saved mixed bar for contact unless HP-09g applies. Estimate clearance between that capture and the matching settled reading. For a confirmed count loss, place contact halfway between the live bar and a fully orange edge at most 500 ms later. Require another coherent orange profile on the same appearance and keep pending damage until the resolved faint. | A live column rules out an orange-only edge. The orange cannot establish a faint or award credit. Keep the measured source time separate from the contact estimate. Reject competing readings, intervening hits, shields and handoffs. |
| HP-09g — estimating contact before a late mixed bar | A recovered player banner under CHARGE-01e has a single mixed bar and a matching living return under HP-09f. The named repeat against that same opposing appearance has its own bounded release and live-to-pending interval no wider than 500 ms. Both impacts independently pass the unblocked charge checks. | Compare the repeat’s two HP frame times relative to its estimated release with the provisional 1.50–1.65 s flight range. Require at least 75 ms of overlap ending before the first mixed bar relative to the earlier release. Use the midpoint for the earlier projectile and HP change together only if it advances contact by at most 500 ms. Keep the saved capture as the damage source and mark the timing estimated. | The range comes from other unblocked Brutal Swing and Ice Punch windows on the Pixel 4 XL recording. It is provisional and cannot establish a hit. Retain the mixed frame timing without the repeat, on a conflict or for a different recipient. Never copy HP, energy, faint or KO credit across uses. See [contact estimation](../../app/src/main/java/com/example/overdex/battle/replay/ReplayPlayerChargeImpact.kt) and [the recorded checks](../../app/src/test/java/com/example/overdex/battle/replay/RecordedPlayerChargeTest.kt). |
| HP-09h — species-confirmed live HP handoff | A newly accepted native species badge identifies a different active Pokémon, but the species testimony has no explicit appearance-start field. | Start the new HP appearance at the badge frame's capture time. Keep the earlier switch time open, reset that side's HP readers at the confirmed boundary, and stamp later HP with the new appearance. A same-species recheck remains on the same appearance unless a switch or entry is independently confirmed. | The badge capture time does not establish the exact switch frame. A charge-camera bar that matches the other side remains unassigned until its recipient is supported. |
| HP-10 — completed Replay | Independent verified red-to-empty proof and a later resolved count loss identify the same side, species and appearance. | Present one fall at the earlier verified HP time with both evidence chains. Keep the count's existing presentation time separate. | Another visit by the same species, ambiguous proof, or another actor/side cannot backdate the fall. Earlier HP proof creates neither an extra count decrease nor a finishing move. Covered by original Sealeo and controlled ownership/resource tests. |
| HP-19 · source-reviewed nonlethal Fast Move | A qualified sided Fast Move receipt has a corresponding archived whole bar and a calibrated sequence of complete source outlines from the preceding living fill through the first cleared damage trail. The same active pair, later archived loss and source-visible surviving fill agree. | Draw the living fill, narrowing orange trail, and observed outline at their own source times. The later archive reading does not start the same trail or inferred border pulse again. Preserve the original HP receipt and move clocks. | Fire, lingering effectiveness text, an opposite-side border pulse, or a partial bar cannot supply the recipient's HP animation. A switch, conflicting hit or faint closes the candidate. This display supplies no extra move, damage evidence, or KO credit. |
| HP-20 · previous appearance's HP recheck in Replay | A check cites a single whole-bar profile stamped to the previous Pokémon, and a sided exact native send-in independently identifies a different current appearance before the profile's capture. | Keep the newer Pokémon on screen. Exclude the outdated profile and any unclassified same-frame fraction from that same outline when projecting HP and deciding whether identity needs to be checked again. | Keep the original profile and recheck in the archive. A missing stamp, competing identity, current-appearance reading, or independently qualified reading still uses the usual rules. |

**HP-18 — corroborated Replay sprite through a visual recheck.** If a bounded
HP or departure recheck closes on the same unambiguous living appearance
without losing a ball for that appearance, Replay may hold the sprite only.
A departure hint additionally requires a side-located native badge within
three seconds. An already resolved loss of a different, outgoing appearance
does not suppress its confirmed replacement. Preserve the gap for uncertain
HP, move ownership and KO resolution. A matching number without the same
identity is not enough; a changed appearance, unresolved departure or
corroborated faint does not qualify.

**HP-14 — independent live bar refresh.** If the native frame reconfirms a
recent, uniquely assigned outline on the same appearance, the visible side
may publish before the other side completes wide recovery. An unconfirmed
single local outline cannot set the home size. A recovery result cannot
replace a newer measurement or cross an appearance, geometry, or lifecycle
boundary. Allow up to two seconds from capture to completion for the single
wide worker. Check age at admission and completion. Keep the original source
time, the 500 ms ordinary continuity limit and the separate HUD freshness
rule. A local miss provides no new HP or faint proof. See the
[wide-recovery split](../verification/2026-12-03-live-hp-wide-recovery.md);
Moondrop performance acceptance is pending.

**HP-15 — live crop lookback.** When a current normal bar or a recipient-owned
charged impact is unreadable, inspect the recent owned crops using their
original geometry and timestamps. Keep separate budgets for ordinary strips
and the calibrated impact box. Treat an eligible settled bar or strictly
verified orange profile as source-timed evidence. Appearance, attempt and
capture boundaries invalidate older copies. Buffered pixels never move the
current charge anchor, create an EMPTY measurement, bridge crops from different
frames, or feed the Fast Move detectors. Current-frame wide recovery remains
available. Fast Move cadence as a capture priority remains a recorded proposal.

**HP-16 — live HUD refresh.** A source-timed, complete and settled opponent bar
can refresh the verified appearance's percentage even if its fill color
is unchanged. Keep the evidence cadence independent of presentation.
Pending damage, an older appearance, unexplained HP, or a rejected crop
cannot refresh the display. One supported live column remains at least 1%.

**HP-17 — observed Pokédex bar travel.** An archived native-frame bar with a
recent, unambiguous source-time species assignment can describe the bar's
center for that side, evidenced variant and capture setup. Keep the original
Article IDs for the highest/lowest points and for the greatest vertical span
within one appearance. Do not apply a player roster to an opponent or label an
unverified variant as standard. Keep charged-impact readings separate from
unclassified phase, and do not pool setups without recorded geometry.
A clipped, missing or contradictory read is not an endpoint. Observed extrema
are not a physical maximum, a complete animation path or a live search prior.
Pokédex links open Replay paused at the cited HP Article's original source
time only when the matching archive and reading are present on this device.
A missing local copy retains the Match ID and timestamp for lookup; it does not
prove the source was deleted. Jumping to a reading does not prove that its
motion was normal-field travel. Real-device coverage remains to be checked.

**HP-13 — proposed charged-phase search coverage.** If a charged-move or shield
sequence begins, retain the relevant ordinary HP territory as well as the
expected impact territory until a complete, source-timed observation supports
relocation. In the reviewed Moondrop Vaporeon Water Pulse recording, the player’s
bar remained on the left during the shielded sequence; a centered-only crop
would clip it. This is a search requirement, not evidence of HP, a shield,
identity, an impact, or a faint. Keep both full end caps and the intervening
interior from the same frame, preserve each appearance and its timestamps, and
fall back to a wider search when ownership or geometry is uncertain. The example
does not establish a universal path, timing, or coverage across devices. See the
trainer annotations and held-out example under
`/mnt/overdex-backup/archives/overdex-device-backups/2026-11-17-hp-corridor-eval/`.

**HP-11 — proposed terminal color sequence.** If, after a source-supported Fast
or Charged Move, the receiving Pokémon's remaining HP fill changes color and
the bar fades away, preserve that sequence as candidate terminal evidence even
without an empty outline or a measured final damage tick. Retain side,
appearance, phase, geometry and capture times. Color change or fading alone
does not confirm a KO, an observed zero, damage amount or killer assignment.
Compare ordinary HP thresholds, damage trails, attack flashes, transparency and
background blending, camera movement, switches and concession. Exact colors
and the discriminating sequence require positive and negative recording checks.

**HP-11 acquisition, November 15.** A source-located complete-bar reading with a
small visible live/damage-color span may request a fixed three-second terminal
visual and particle sampling window, including when other columns are unknown.
The bar and later frame measurements remain independent source-timed evidence.
This is attention only: the visible span is not necessarily all remaining HP,
and a nonlethal hit or living recall can trigger the same acquisition. A
frame-local missing-bar hint may likewise request a window without inventing an
Article for the hint; only actual preserved crops and measurements are cited.

**Terminal capture priority, November 15.** When a fresh, complete-bar color
measurement or a frame-local missing-bar hint requests terminal attention, a
fixed three-second priority window can pause new routine charged-button label
and effectiveness captures and sparse diagnostic HP image capture. The HP,
attack and cry audio, species, shield, ball-count, announcement, result and
terminal readers remain active. Already captured OCR work may finish. Repeated
hints cannot extend the window; timeout resumes routine capture even when a
Pokémon survives or a switch remains unresolved. This is scheduling, not a
hit, faint, zero HP or result; the accepted bar testimony retains its original
source clock. Direct frame-local attention can precede Timeline publication;
only real captured crop Articles are cited by a direct visual sequence.

**Trainer clarification, November 15 — proposed interpretation:** “if there is
any green, yellow, or red to the left of the orange, then the hit is not a ko.
if there is only orange in the hp bar, we typically have a faint”. For a
complete, clearly readable bar belonging to the same recipient, preserve a
visible live-color sliver to the left of the orange segment as evidence of
surviving HP in that frame, even if it is only one pixel. A later hit or
unfinished damage animation can change the outcome, so retain subsequent
source-timed evidence. A complete orange-only bar is a terminal candidate, not
an automatic faint or a measured empty bar; compare repeated frames, departure,
count and later positive HP for the same appearance. Missing or clipped caps,
obscured pixels, uncertain colors and background blending remain unknown rather
than being filled or excluded merely to reach either conclusion. See the
[Sealeo background counterexamples](../verification/2026-11-15-sealeo-background-ambiguity.md).

**Trainer-reported shield and pending Fast Move, November 15:** If a target's
remaining HP turns orange while its Charged Move interrupts a player's Fast Move,
keep the pending hit, charge and any shield decision as separate source-timed
evidence. In the reviewed Vaporeon match the player shielded Water Pulse and
Vaporeon then departed; the trainer identified Incinerate as the finishing hit.
Do not mark the target fainted merely because pending damage appeared before
the shield choice, or discard a supported pending hit because a charge began.
The trainer also proposes that, if the Charged Move instead defeats the attacker,
the target can retain HP and the pending damage can reverse. That counterfactual
was not exercised in this recording and requires a separately observed control.
See the [recorded exchange](../verification/2026-11-15-vaporeon-shield-incinerate.md).

**HP-ROLLBACK-01 · December 21 trainer clarification, pending validation.**
“pending damage is cancelled if your pokemon faints before the next attack”

Test whether A must survive until its next opportunity to attack for pending
damage on B to apply. Compare A fainting, surviving and attacking again, and
surviving while deliberately pausing. Record the first settled or restored
whole bar on B separately from A's next possible turn and next observed use.
Run these comparisons for both Fast Move trades and Charged Move interruptions.
A missing next attack alone cannot establish cancellation. Preserve independently
observed simultaneous KOs (END-04). The [Dive recording check](../../app/src/test/java/com/example/overdex/battle/replay/RecordedPendingIncinerateTest.kt)
covers restoration after an interrupted Incinerate.

**Complete-bar evidence continuity, November 15** — Orange represents pending
damage. If it appears or disappears alongside live color on a readable complete
bar, record the change at that frame's source time. Pending damage can reverse.
It cannot by itself establish settled HP loss, a confirmed hit or a faint.
An unreadable sampled frame interrupts a pending
orange-only persistence run without creating an empty measurement or discarding
the last usable geometry. A dropped or never-delivered frame remains a separate
capture limitation. See the [reader verification](../verification/2026-11-15-hp-reader-update.md).

**User-stated timing interpretation, pending validation:** In the Sealeo
exchange, the remaining sliver's fade and disappearance represent the final
hit's damage resolving at the end of the turn. Compare this interpretation with
source-timed move, whole-bar and disappearance frames in independently labelled
KO, nonlethal and living-switch recordings. Preserve the visual fade interval
separately from any inferred damage-resolution clock; the first dim frame or
last visible pixel is not automatically an exact turn boundary. This timing
interpretation does not itself establish the move's identity, recipient, faint,
or a measured zero, and it does not override an independently visible survivor.

November 13 offline experiment: sustained orange-only fill inside a complete
outline appeared in 12 of 13 selected KO sequences and none of 12 nonlethal
comparison windows; the remaining KO had no confidently measurable complete
outline. A near-lethal Sealeo hit briefly fooled the single-frame color test,
but not the repeated-frame test. These selected-window results are exploratory,
not a universal KO classifier. See the [complete-bar color/fade study](../verification/2026-11-13-hp-color-fade-study.md).

If both rails and both end caps are not supported in the same captured frame,
the whole-bar color/empty assessment is unknown. A surviving fragment, an
orange-only fragment and an empty fragment can all come from one nonlethal
bar. Use HP-09's shared capture territory; do not combine partial percentages.

If complete-bar terminal color persists, it may arm a terminal watch, but must
not itself timestamp a faint or suppress supported pending attacks. One reviewed
Camerupt bar remained orange-only for about 13 seconds before departure.
Retain source-timed fade/departure evidence separately; a subsequently identified
live remainder contradicts the candidate. The offline study measured the color
candidate automatically and reviewed fade/departure manually; it did not add a
production faint rule or infer a missing killer move.

November 13 follow-up, offline only: [complete-bar tracking and relative fading](../verification/2026-11-13-hp-tracking-relative-fade.md)
preserved the tiny Sealeo survivor and produced no terminal candidates in 12
nonlethal windows, two ordinary-switch windows or two screen-transition windows.
Eight controlled variants checked isolated fade, global dimming, missing bar
ends and camera translation. Relative brightness fading was not a reliable
mandatory KO gate: only one correctly owned two-frame fade survived review of
13 KO windows. This is a selected-footage result, not live acceptance.

If an independently observed species/appearance boundary occurs, clear the old
bar's pending color/fade state at the boundary's source time even when geometry
looks continuous. The geometry-only experiment carried Sealeo's state into
Vaporeon's entry; an independently annotated badge change at video 48.220044 s
prevented that late confirmation. Geometry continuity alone is not actor identity.

If a bar and the surrounding scene dim together, do not treat that as independent
local-bar departure proof. If low-light geometry continues a previously complete
bar, retain its geometry/confidence separately; missing ends still mean unknown,
not empty. Colors visible through a fading bar may belong to the background, so
they cannot alone establish surviving HP or revive an actor. Relative fading can
support a terminal sequence, but its absence cannot veto other valid KO evidence.

Trainer clarification, November 13: “sometimes there isnt a final damage tick.
sometimes the bar just fades away. however, if a charge move or fast move ko's an
opponent, the color of the HP remaining in the hp bar changes”. HP-11 records
that observation as a testable sequence, not a validated universal color rule.
The reviewed Cramorant orange-only remainder described above is a relevant
existing example. Absence of a final damage-tick Article is not itself a failed
KO test: observed damage and inferred terminal outcome have separate acceptance
conditions.

Implementation work, November 13: complete-outline color measurements have a
separate payload from HP amounts. An orange-only interior may retain an owned
geometry anchor; it cannot publish zero HP or a faint. Repeated samples use
capture time, and appearance boundaries clear pending color and geometry even
for another visit by the same species. Fading remains optional supporting
evidence, not a required condition. See the [complete-bar implementation report](../verification/2026-11-13-complete-bar-implementation.md)
for the current verification and device-trial boundary.

November 13 controlled paired-match check: expanding the Pixel charged-impact
territory recovered eight complete recipient-bar frames for the final Shadow
Ball where the previous territory recovered none. The production color predicate
still produced no sustained candidate in the selected lethal windows. If uncertain
pixels occur in the unfilled portion of an otherwise complete bar, retain their
location separately from the remaining fill's color: blue scenery and underlying
artwork in that portion triggered the current global uncertainty veto. This is a
diagnosed classification limitation and a proposed next refinement, not permission
to ignore tiny live fill, pointer trails, uncertain fill pixels, or missing caps.
The [expanded-territory reader comparison](../verification/2026-11-13-expanded-hp-reader-comparison.md)
records lethal, nonlethal, switch, and recipient-camera controls. These results do
not validate a color-only faint rule.

**Candidate preprocessing checks, not validated recognition rules:** if a color
mask is applied, retain its original source frame and the complete-bar geometry;
masked pixels are not observed empty HP. Multiple filters of one frame are
correlated measurements, not independent witnesses. Compare local outline
contrast with surrounding scenery before calling a brightness change a local
fade. Motion relative to the background may support a departure hypothesis,
but camera cuts, attack effects, scene motion and ordinary switches must remain
negative controls. Do not require a particular filter or motion result for a KO.

November 14 implementation: after complete-outline acceptance, dim non-HP-hue
uncertainty strictly beyond a coherent orange remainder may be excluded from
the color test. A recognized live pixel anywhere prevents masking; dim possible
HP, bright effects, and uncertainty before/inside the fill remain protected.
Preserve the original pixels and publish masked/unresolved column counts.
The mask cannot create zero HP, repair a clipped bar, or confirm a faint.
The [background-mask comparison](../verification/2026-11-14-hp-background-mask.md)
found eligible background exclusions but no newly sustained lethal-color
sequence in the controlled paired match. Remaining edge colors cannot be
discarded merely because the labeled outcome is a KO; tiny surviving HP is
still a competing explanation.

HP-09 records the trainer’s November 12 request to let the normal and charged-impact HP crops share their image when a bar crosses the boundary. The live charged reader shares capture-space territory, not historical screenshots. Complete-outline requirements remain in force. See [handoff verification](../verification/2026-11-12-shared-hp-territory.md); live device acceptance remains pending.

HP-06/07 use the same source-time resolver for live publication and completed
Replay. HP-08 guards consumers that cannot retract permanent roster/audio state.
See the original [Replay verification](../verification/2026-11-11-verified-hp-replay-faints.md)
and the [live integration record](../verification/2026-11-12-live-verified-hp-faints.md).
The retained Tinkaton pixel fixture supplies a positive case; the living Carbink
recall supplies a negative case. Reprocessing video pixels in a test does not
add missing HP measurements to an existing archive.
| MOVE-04 | A supported Fast Move impact lacks a resolved reference duration. | Replay may show a neutral decorative flight ending at its source impact, clipped to the current appearance and ordinary-play window; an impact exactly at entry can be an impact-only marker. | The decoration cannot identify the move, assert its cadence, generate energy/extra uses, shift source HP time, or borrow flight time from a previous appearance or charge sequence. |
| MOVE — repeated charged banner in completed Replay | A fresh announcement crop names one active performer. Its OCR retains the move up to a merged final double `l` and exclamation mark. The same appearance has an earlier independently recorded use with an exact announcement and matching energy-spend record. | Recover the unique legal spelling on the later attack and retain the later crop’s time. The earlier use corroborates only the spelling. | A competing spelling, ambiguous side, different appearance, missing fresh announcement or uncorroborated prior use leaves this repair unavailable. Pixel archive `d2895133` contains two distinct Shadow Balls. |
| MOVE-04 — Fast Move timing in Replay | A known Fast Move has a same-time recipient damage reading near the start of an appearance, and only part of its windup fits on screen. | Keep the observed impact and shorten the displayed windup. Mark the adjusted animation timing as inferred. | Within a continuous exchange a later witness can align to a nearby beat. The evidence schedule retains the observed uses. MOVE-04a supplies any additional beats for playback. |

### Pre-QTE player Charged Move identity (candidate rules)

**A ring is not a use.** A white ripple over a future charge slot while
the button is hidden or unconfirmed can indicate an attempted tap (trainer
testimony), not readiness, accepted input, or an energy spend. In the
December 8 Moondrop recording, rings persist over the Brutal Swing area
around 1:05 even though the controls are hidden. The trainer also reported
roughly once-per-second ripples synchronized at both button centers.
Treat that pattern as a common-mode negative control for tap attribution,
not as proof of a tap on either slot or of where the animation originates.
Cadence alone cannot identify a physical tap; a ring is optional corroboration.

**Track the native control, not the ripple.** If one correctly identified
control, in the same player appearance and geometry, shows a local press
response (the button itself enlarges, its move label grows and moves
down, and its lower effectiveness line may move out of view), record that
slot as an early candidate. Compare with its own baseline where visible
and with the other control in the same frames. A positively observed
non-ready alternate that stays unchanged is a useful rejection; an
unreadable fill is not non-ready. Neither same-type QTE nor a common camera
move identifies a particular move. An independently supported transition
into the player's preparation can corroborate the candidate. An accepted
move name or genuinely linked spend settles identity; contradictory
evidence cancels the candidate. Do not declare release, damage, shield,
energy spend, or a KO from the response animation. If both controls respond
or no slot can be resolved, keep the name unknown.

**Reference, not a live detector.** Around 1:06.2 in
`Moondrop-2026-12-08_10-29-10-Nj0sgR.mp4`, Brutal Swing is enlarged and
lower while Dragon Pulse is smaller and partially filled. The controls
then disappear and “Get Ready!” appears by 1:07.2; the later named
announcement independently confirms Brutal Swing. The slot response is
brief and the archived fill witness did not retain a usable paired
sample of it. A bounded high-rate native control sample is a test target,
not evidence that the app already sees this. Test both-ready and
same-type alternatives, symmetric ripples, hidden or obscured buttons,
and attempted taps with no preparation before promoting this rule.

Independent offline controls: in the [October 23 Moondrop recording review](../verification/2026-10-23-charge-video-99fe41cb.md),
the right-hand Dragon Pulse disk and its own label enlarge around 1:09.1
while Brutal Swing's label stays at its baseline. The selected control
briefly returns toward normal size within the same transition. Around
1:26.1 the left-hand Brutal Swing disk and label show the mirror pattern
despite overlapping white touches. Around 1:36.2–1:36.7 there are rings
with no native disks or move labels. Treat brief recovery as part of one
possible episode, not proof that the candidate failed or that a second use
occurred. A [one-clip sampling check](../verification/2026-10-23-charge-button-growth.md)
shows why requiring two enlarged frames can miss brief responses; it is
not a cross-match accuracy estimate. These are manually reviewed test
windows, not an implemented live detector or confirmation from ring shape.

**MOVE-04a — Continuous Fast Moves in completed Replay (presentation only).**
Once a timed use identifies a Fast Move and its duration, Replay assumes the same
attacker starts another cycle at the earliest eligible turn. Each side runs on
its own clock. The animation, optional attack sound and small **Inferred** marker
describe the same cycle. Selecting the marker identifies the last confirmed use
and the duration in turns. A saved moveset alone supplies no timing anchor.

A supported hit occupies its own beat. An off-beat use resets the rhythm.
A capture gap can contain inferred beats while both appearances remain eligible.
A switch, faint, unambiguous decrease in a native Poké Ball count, recorded
connection interruption or match end cuts the rhythm. A first count only
establishes a baseline. A count cut alone assigns no faint or KO credit.
A charge or shield sequence pauses ordinary cycles. A late QTE grade can bound
its opening when the previously visible charge buttons have disappeared.
A complete first loss followed by a partial read of a displaced/smaller
ring is not a return to ordinary play when an accepted grade corroborates
the phase. A last supported damage receipt may share that first loss frame:
retain it and withhold only later speculative cycles. A compatible returning
control, subsequent supported attack, changed geometry, interruption or
missing grade invalidates that estimate. Validated on the December 28 12:28
Pixel recording: the +67.480 Confusion receipt survives, and speculative
+69.480/+71.480 cycles are removed; Trailblaze credit remains unchanged.
Keep every supported attack in that interval. When the same pair returns,
visible battlefield controls or a supported ordinary cycle can restart playback.
Independently supported attacks already in flight keep their evidence. A
returning Pokémon needs a new timing anchor.

When reliable whole-bar readings bracket a beat and rule out the previously
measured damage to that recipient at the available pixel resolution, Replay
suppresses the inferred attacks and waits for another supported use on that
side.
A native incoming-charge cue can close the ordinary window before the usual
settling delay. For an extra projected player beat only, a prior supported
damage tick with paired native complete profiles and a later matching positive
live edge with no orange, beyond the normal landing jitter and before the
cue, can veto the projection. Require the same recipient appearance and
ordinary geometry, corroborating continuous numeric readings, no intervening
stat change, contradictory profile, other loss, or capture gap. Compare the
relative live-edge changes so a consistent small rail offset is not itself
damage. Do not use the moved camera bar. In the December 28 12:28 Pixel fixture,
the source +12.413 Low Kick reduces Sneasel from 129 to 89 live columns with
39 orange; the +14.114 complete ordinary profile retains 89 with zero orange
before Attack incoming at +14.464. The source-timed hit survives; the
extra +13.644 projected Low Kick is not a witnessed attack. This gate does not
reject independently supported uses or assign damage or credit.
 If two predicted attacks span one resolved loss, the measured live edge,
orange trail and settled positive HP can place one inferred landing at the
first frame showing that loss. Missing frames, an unreadable bar or an
unresolvable change leave the timing open. At the end of a match, the losing
side’s last Pokémon can show a live sliver turning orange while its precise HP
remains unknown. If the previously visible battlefield controls then disappear
and stay absent through the recorded result, the first corroborated loss of
controls can close the speculative rhythm. Later evidence of ordinary combat
invalidates that estimate. The uncertainty window supplies no faint or KO time.
The Replay HP border pulses when the displayed Fast Move lands. With two
qualified positive whole-bar readings around multiple supported attacks of
the same move and a single aggregate loss, Replay can display that loss in
equal steps at the landings. This estimate requires the same uninterrupted
pair and gives way to individually measured damage ticks. A rhythm-only
attack supplies no HP loss, energy or faint credit. The archive retains
its original clocks. A supported damage tick can animate on the nearby
established beat within the same exchange and capture-jitter allowance. Its
original HP and impact-witness Articles still cite their own capture times.
Off-beat and terminal hits keep their existing presentation anchors. END-04b
can refine a shared cry-based landing for two already credited hits. An empty
beat never invents damage.

**MOVE-04a — Anonymous hits and late HP samples.** Before playback, use
the recorded Fast Move duration when known. If a name is missing, all
applicable Fast Moves must agree on an explicit turn count to supply a
duration. That agreement supplies no name, damage value, sound or energy.
Use linked positive HP losses to place the landings. The first matching
lower bar can support a beat even when the final damage report arrived
later. Keep the attack, its marker and the visible HP step on one clock.
Preserve source times, independent finishing evidence and checked impacts.

A single intermediate reading can separate two hits only with matching bar
geometry, repeated surrounding levels and two subsequent losses of the same
size. At the opening only, if the number of cycles from GO agrees with the
loss from assumed full HP to the first repeated reading, show the intervening
steps as estimates. A gap alone supplies no damage. Stop at an appearance
change, a contradictory bar, a connection interruption, charge, shield or
combat boundary. A living sliver stays positive. Orange alone supplies no
settled step. These estimates cannot create a faint or a finishing attack.

For ordinary hits captured close together, use the latest common beat that
fits between each last higher bar and first supported lower bar. Keep the
opening turn intact. After a charge, only the visible part of the first
windup may be available. A missing release banner can leave the return open.
Two clear bars followed by simultaneous losses on both sides with matching
pending columns can establish that ordinary play has resumed. When three
such paired ticks were combined, align them only if the intervening readings
on both sides permit each beat. An unnamed move needs independent border
cadence and stays unnamed.

Two compressed losses without tick reports need a repeated high level,
two distinct positive lower levels with matching pending columns, and a
known move duration from the same appearance. A lone border pulse over a
one-column fluctuation can share the subsequent supported hit if no separate
tick exists. Keep the original readings and their capture times. This
reconstruction alone supplies no new energy value or KO credit.
See the [bar controls](../../app/src/test/java/com/example/overdex/battle/replay/ReplayOrdinaryBarsTest.kt)
and [recorded exchanges](../../app/src/test/java/com/example/overdex/battle/replay/RecordedOrdinaryImpactTest.kt).

**MOVE-04b — Energy balance in completed Replay.** Use the matching archived
energy gain for each admitted Fast Move. When that derivation is missing, a
confirmed move identity or a matching saved team move can supply the reference
gain at the supported impact. If accepted hits lack an energy value, widen the
estimate. A recorded spend greater than the accounted balance establishes that
some gains are missing. Show the possible remainder up to the cap less the
recorded cost, or unknown when the estimate spans the entire bar. These are
presentation estimates from the available record. Rhythm-only animations and
a higher-energy identity tie-break supply no energy gain.

**MOVE-04c — Saved announcements in a Replay evidence gap.** If the last
established attack precedes the recorded result by at least 12 seconds,
compact saves keep a bounded sample of the last 52 seconds of announcement
crops with their source clocks. In completed Replay, legible phase and entry
messages from those crops can interrupt the Fast Move rhythm. A named charge
still needs a legal move and a resolved active performer. A move name in the
HUD, an empty crop, or a result supplies no attack, damage, or faint. This
review leaves the original testimony intact. Two consecutive original dark
strips within twelve seconds of the result can stop speculative attacks if
there is no later battle activity. The screen transition supplies an animation
boundary only.

**MOVE-05 — finishing association; bounded Replay implementation November 14.** If an
existing supported move is directed at the same opposing appearance that an
independent evidence chain establishes fainted, and source-time ordering and
pending-hit evidence leave that move as the unambiguous cause, associate the
existing move with the faint and retain both evidence chains. An absent empty
outline or final damage-tick record does not by itself forbid that association.
Do not create an extra attack, guessed damage or rewritten timestamp. Mere
adjacency is not enough when a pending Fast Move, switch, shield or mirror-side
ambiguity supplies a competing explanation. The trainer's Camerupt mirror case
is [recorded for review](../verification/2026-11-14-replay-actor-and-finishing-link-report.md).
The completed-archive path now links a named, independently sided charge to one
uniquely count-resolved outgoing appearance when its replacement follows within
eight seconds of the charge source time. Unchanged native shield readings must
bracket the exchange; a missing bracket, shield conflict, competing use (including
an unscheduled canonical Fast Move), surviving receiving HP after the presentation
impact, intervening phase/reset/result, or changed actor prevents association.
The eight-second bound is a conservative candidate limit tested on this recording,
not a universal game timing rule. The existing charge impact drives the faint
pose and inferred depleted endpoint; original move/faint clocks and separate
move, faint and shield references remain available. This does not manufacture a
measured damage tick or backdate the badge count. See the
[Rock Tomb verification](../verification/2026-11-14-rock-tomb-faint-association.md).
Pixel's unresolved mirror performer, aggregate losses and the unrecorded final
Gourgeist faint remain outside this path. Live inference is unchanged. MOVE-02's
appearance ownership also forbids assigning Camerupt's use to an earlier
Turtonator appearance.

**MOVE-05 — mixed-audio additions; completed Replay, November 15.** A uniquely
owned mixed-audio candidate, independently supported recipient effect, and
compatible complete-bar color change may recover a hit without deciding whether
it was lethal. Separately, a uniquely owned mixed-audio candidate with compatible
attacker motion, an independently localized repeat cry, and a uniquely resolved
team loss may support a finishing association when the appearances and phase
remain consistent and no competing attack intervenes. A landing displayed at
the cry is an estimate for presentation, not a measured damage time. Preserve
all original clocks and testimony; missing loss evidence, a living switch,
ambiguous ownership, or a competing attack must not create a KO. See the
[recorded verification](../verification/2026-11-15-automatic-finishing-recovery.md).

**Replay requirement — show events established by their consequences (November 30).**
If independently supported Events can only be explained by a particular
Event having occurred, show that Event by name in Match Replay even if no
Witness captured it directly. Label it as inferred and cite the supporting
Articles. Keep separate what the evidence establishes about occurrence,
identity, time, and cause; a known faint may have an unknown move or only a
time window. If a plausible alternative remains (for example, a concession
during QTE, or a team-count drop with unresolved ownership), do not promote
the proposed explanation to a named faint. This is a presentation requirement,
not authority to write an inferred Event back as original Testimony or a
claim that every existing Replay path already meets it.

**MOVE-05 — Finishing ownership across publication and playback.**

Every confirmed faint opens one review keyed to that faint. Search the opposing
attack history on the source clock. A late report may revise the same claim
without creating another attack, faint or landing. A known opposing appearance
can own a KO without a known move. That partial decision supplies no impact time
or animation. Match results alone do not prove a faint. A native ball decrease
leaves another team member, and a reading of zero balls is invalid.

A saved performance with a named faint can remain credited when the sprite track
has a gap. Require the cited occurrence, source side and time, consistent
identities, and no block or stronger contradiction. A withdrawal removes that
occurrence from consideration. Two conflicting candidates cannot be resolved by
their order in the file. Simultaneous KOs require two directed decisions.

Live suggestions remain provisional. Drain accepted testimony before publishing
the final revision. Prepare the evidence available in a legacy archive once per
view, keeping the original rows and clocks. Freeze the decisions, source citations,
and which impacts were observed or inferred before exposing playback. Entering
Replay, seeking, rewinding or casting must never select a different owner.

**MOVE-05 — two paths to finishing-hit credit in completed Replay.**
Either path can establish one KO link. In both paths, resolve the attacker,
the specific move use, and the recipient appearance on the source clock.

| Rule | If | Then |
| --- | --- | --- |
| MOVE-05a · Watched impact | A supported, sided Fast Move cites a qualified recipient tick to zero, or a uniquely owned, completed Charged Move has a qualified recipient impact tied to that charge. Separate evidence establishes that the same recipient appearance fainted, and the impact and faint belong to the same exchange. | Credit the supported move that caused the impact. Retain the observed impact and the evidence for the faint with their own references and clocks. |
| MOVE-05b · Departure cry | A localized cry independently qualifies as the established recipient's departure faint under CRY-06, and exactly one supported, correctly sided attack could have hit that appearance before the cry within the applicable move and phase window. | Credit that attack even when the final HP tick is missing. Use the cry onset for the faint, and label any landing estimated from it as inferred. Where the source impact is unavailable, leave measured reception empty. |

A terminal-faint decision may also support a completed charge when it explicitly
cites that charge and establishes the recipient and exchange. Count and audio
inference retain their own basis. Move power, type, energy, and effectiveness
can narrow the candidates. Treat facts derived from the same move record as
related context. Apply the shared conflict checks below to either path.

The November 27 3:28 Moondrop archive `a6db17e9` verifies MOVE-05b in
`RecordedGolbat1528ReplayTest`. Golbat's second Shadow Ball announcement at
1:26.232 precedes Vaporeon's final cry at 1:27.312. The receiving HP frame is
unresolved, and verified live HP after the first Shadow Ball rules that earlier
attack out. The second attack receives the sole KO credit.

For an independently established final faint, the last supported attack on
that same appearance is the default inferred finisher when it fits the move
and battle-phase timing. Stronger evidence such as a measured impact, a
confirmed block, or a later verified living HP reading can replace or rule
out that link. Keep credit open if competing pending attacks leave the
recipient or the order of impact unresolved. A result alone leaves the
faint open.

At match save, a settled whole bar showing the same recipient alive after the
charged-impact window rules out that charge. If a timed departure cry establishes
the faint, Saved Match review can check for a later sound matching the attacker's
supported Fast Move on the correct side. The same appearances must still own the
exchange, and the move must meet its finishing window. Keep the faint if the sound
cannot establish a move, with the earlier charge excluded from credit.

When the last active Pokémon's departure cry already establishes a faint and
the opposing attacker is known, check that attacker's sound even if no earlier
use was reported for this appearance. The recipient's own Fast Move audio is
still evidence of its actions, but cannot compete for credit for its own faint.
If both sides could have made the same sound, leave its owner unresolved.
Require a distinct onset before the cry within two move durations, matching
original audio, unchanged appearances, and no conflicting charge or later
survival. Revise the credit on the existing faint. Without a measured impact,
the landing at the cry is inferred.

A delayed charged-move announcement can release held Fast Move evidence
from after the impact window. Keep the original times and sides of those
hits. Leave individual ownership open during an unresolved badge check.

When the fragment check cannot establish a terminal cry, the save reviewer can
compare a complete cry in one original audio clip against the known participants.
Require one remaining ball, a uniquely sided recipient, the terminal exchange
window, and no later supported combat or survival for that recipient. Keep the
clip and cue time as evidence even if neither cry check succeeds. Unreadable
frames and an audio gap leave those intervals unknown.

A valid credit from a repeat banner can attach to the completed charge at its
cited opening time. Require the typed opening, the
same attacker and recipient appearances, and an uninterrupted announcement
episode. Preserve the opening time for the attack and the repeat's own
source clock and reference. November 24, 6:15 p.m. archive `110aa81e` tests
this route with both orange impact readings withheld.

Use one decision per fainted appearance for the attack marker, projectile
landing and faint marker. A later identity change does not transfer credit to
the incoming Pokémon. Merge corroboration for one occurrence, including a
typed banner that cites its named announcement. Check pending and unscheduled
uses by source time across both move kinds. Withhold credit when distinct
attacks could explain the faint, ownership conflicts, the relevant charge was
shielded, the recipient switched while alive, or qualified surviving HP is
seen at or after the proposed finishing reception. A tiny live sliver before
reception records earlier HP. A supported attack without a resolved name
can display its move kind. A result alone leaves the cause unresolved. Keep
all original testimony and times.

**TEAM-01 and MOVE-05 — one faint signal and the last possible recipient.**
Each side has one live faint witness. Its signal goes to custody once for a
resolved loss. The HP frame, cry, badge decrease and other corroboration retain
their own clocks and evidence IDs. Restarting the witness does not renew its
allowance. At the capture instant a trusted badge with three, two, one or zero
balls permits zero, one, two or three cumulative losses respectively. A fresh
departure after that instant may establish another loss. The winning side can
announce at most two faints. The losing side can announce at most three. If two
have already been announced while the outcome is open, keep a third supported
decision pending. A result alone cannot supply a victim, attack, or cause.

When the opposing side has a single possible recipient, a uniquely owned attack
and an independently resolved faint close together can establish an inferred
finishing link. Require the same recipient appearance, a completed unshielded
charge or supported Fast Move, and no conflicting attack, intervening switch or
subsequent live HP. Replay marks a confirmed faint cry at its source onset. Without a confirmed cry,
show the window from the last supported living observation to the earliest evidence
of departure. Show an upper bound alone if the lower bound is unknown. Keep attack,
reception and original faint testimony on their own clocks.

**MOVE-05 — charged impact and a tracked departure.** When a named charge changes
the last recipient's complete live bar to damage color, require a localized flash
that contracts and clears on actual frames in the same charge phase. A matching
last-ball badge and result support one faint. Use the impact frame for the
projectile and the clear frame to bound the faint. A competing supported attack
leaves the faint visible with its cause unresolved. A shield, switch, surviving
HP, or missing departure evidence blocks this route.

**MOVE-05 — Fast Move finish on either side in completed Replay.** A complete
low-HP bar followed by damage color on the same side can locate a landing.
Resolve the recipient at the source frame. When an older appearance tag
conflicts with a newer, independently read badge from before the hit, use
the verified appearance and retain both original observations.

Evaluate the faint before assigning credit. A distinctive departure cry with
last-ball evidence can support the final faint. When the ball read is missing,
require a nearly resolved damage profile, a localized flash confirmed in a
saved crop, clear follow-up samples, and a consistent result for that side.
If the saved audio includes the start of the cry, use it for the marker.
Otherwise retain the supported time window.

Compare the hit sound against both active move pools. If the attacker's move
identity is open, require another strongly matched effect from the same
appearance. Use the damage-colored frame for inferred landing timing.
Preserve the original crop, audio, and measurement clocks. A competing hit
can leave a known faint without credit. A new active appearance, later
surviving HP or a result alone cannot supply this finishing link.

**MOVE-05 — shield bracket for a count-resolved charged finish, November 18.**
If an independently count-confirmed faint follows one named player charge, a
nearby pre-QTE shield reading can bracket that exchange with an unchanged
post-replacement reading. Require the same appearances, no intervening charge
or observation boundary, and a reliable full-outline sample during impact
that cites a crop from this QTE. The pre-QTE reading may precede preparation
by up to four seconds in this path. The empty-looking outline corroborates the
exchange while the independent team loss establishes the faint. Its uncertain
interior supplies no measured reception timestamp. A surviving sliver after
the sample, a living switch, or another plausible attack withholds credit.

**MOVE-05 — retained finishing announcement.** A full frame whose calibrated
HP crop exactly matches a unique source-timed crop can restore a missing
announcement for completed Replay. A named player charge, an opponent damage
trail and a native win can support credit when the last opponent's departure
has two independent cues among a qualified cry, a localized departure burst and
a native 1-to-0 ball count. Multiple clips of the same cry corroborate one cue. Use the
first supported impact frame for the projectile and the cleared frame for the
faint. Uncertain interior pixels leave the measured damage time and zero HP
unknown. A living return, surviving HP, shield, competing use or unresolved
ownership withholds credit. File modification time only narrows the image search.

**MOVE-05 — lethal-damage feasibility, proposed November 18.** If the
recipient has a reliable exact 1 HP immediately before a confirmed damaging
hit reaches that appearance, a hit that removes at least 1 HP is lethal.
Use a qualified damage bound to exclude a candidate that could not have
finished the target. A displayed HP fraction or one visible fill column
does not establish exact HP, and base move power does not establish damage
dealt. A Poké Ball count decrease resolves a loss through the appearance
history. Credit the previous opposing hit only when it reached that
appearance and no other hit can explain the loss. This proposal does not
supply missing hit, HP, or owner evidence.

**Charge-impact attention, November 17.** A witnessed contact inside a charged
control can prepare the opponent's impact reader ahead of the QTE. A centered
gold grade pattern with recent low-HP geometry can also request a bounded scan
ahead of OCR. These cues schedule observation. The dedicated OCR still witnesses
the grade and a separate announcement identifies the completed move. A small
orange-dominant fill with one or two red columns may request continued visual
sampling while retaining every surviving red column and its live-color status.
Paired rails and caps are still required, and a faint needs independent evidence.

**MOVE-05 review proposal — November 14, not implemented.** If native evidence
has established zero shields for a side in the same Match, consider carrying
that zero forward for finishing-hit association rather than requiring a fresh
reading during every charge. Reset and conflicting evidence must invalidate that
carry-forward; this does not authorize stale positive shield counts or bypass
actor, surviving-HP or competing-move checks. The new Moondrop Earth Power →
Rapidash case is blocked by this fresh-reading requirement despite repeated zero
readings. See the [new-match review](../verification/2026-11-14-new-moondrop-finishing-review.md).

**MOVE-03 clarification — tested diagnostic, November 14.** A border pulse and
an HP step can describe one hit even when the step's confirming sample arrives
more than 450 ms after its initial lower reading. The paired Pixel recording
reproduces this duplicate presentation. However, sharing that confirmation frame
alone does not prove sameness: a separate small or fast hit can occur then.
Widening the general merge window can swallow genuine rapid attacks and finishing
hits. Zero orange pixels likewise does not disprove a valid blue border flash.
Retain the independent evidence and require additional same-occurrence support.
See the [recorded overlap study](../verification/2026-11-14-hp-confirmation-duplication.md)
for the three experiments and counterexamples. No production rule changed in this study.

**MOVE-06 — implemented Replay reconstruction, November 14.** If an entry
announcement is bracketed by independent badges showing exactly one side changing
to the announced species while the other remains unchanged, Replay may assign the
announcement to the changing side even in a mirror. The first subsequent badge
must agree within the existing eight-second lookup window. Missing, conflicting,
simultaneously changing or reset-spanning evidence does not establish this repair.
Retain the announcement and badge references; leave archived attribution intact.

**Last remaining sprite in completed Replay.** If a side is down to its last Pokémon,
a health discrepancy can reopen HP verification. When the same appearance is
confirmed on both sides of that check with one ball remaining, keep its sprite
visible through the gap. HP, attack ownership and faint credit still require
their own evidence. A fresh departure or count-loss check is a separate event.

**Nicknames in completed Replay.** A native player badge can identify a nicknamed
attacker when its text matches the actor in the completed move announcement,
a player QTE grade establishes the side, and only one of three fully configured
team members has that charged move. Keep punctuation when comparing nicknames.
A competing prompt, an intervening handoff, or conflicting identity evidence
prevents the reconstruction. Date the identity to the badge frame.

**MOVE-07 — implemented Replay reconstruction, November 14.** A legally resolved
charged-move announcement shared by both active species may inherit its side from
an unambiguous Get Ready or Attack Incoming cue within the existing ten-second
preparation window, provided neither appearance changes and no conflicting cue,
active faint, intervening ordinary use or separate completed charge interrupts it.
A delayed faint for a different outgoing species does not terminate the current
preparation. This resolves move ownership/name only; it does not prove damage,
a faint, or the finishing-move association. Pixel's missing cue in the paired
recording remains an explicit unresolved case.

**MOVE-08 — implemented Replay HP recovery, November 14.** If successive
accepted HP samples relocate substantially, change bar size incompatibly, or
change source dimensions, establish a fresh HP baseline. Do not infer one Fast
Move from the difference across that discontinuity. Preserve independent pulses,
accepted uses, source HP values, and later corroborated losses at the new position.
This is not a claim that no damage occurred while the camera moved. Ordinary
bobbing, tiny remaining HP, and an equal confirmation frame do not by themselves
suppress an independently supported attack. The paired Pixel case retains three
attacks; its first retained pulse still has delayed source timing. See the
[repair verification](../verification/2026-11-14-hp-confirmation-repair.md).

**MOVE-02 exact-energy clarification.** Live cadence may provide the resolved mechanical
definition directly. An older name-only identity can support exact generated energy only
if the applicable move pool is complete, the name has exactly one definition, and that
definition agrees with the recorded reference duration. Duration can veto a unique
lookup, not pick a definition from several. Keep the original hit even when exact energy
cannot be awarded. A supported use is eligible only once and only within its own appearance.

**MOVE-02 bounded estimate (proposed).** If a complete pool leaves multiple compatible
definitions, preserve the discrete possible gains separately from exact energy. For
example, two independently supported Psycho Cuts in one unchanged Aegislash form give
either +12 or +18 generated energy while its form is unresolved, not +15. The display
may summarize that as +12–18 but must not count audio as a use, treat the bounds as stored
energy, or carry a form assumption across a switch. A later form read must be tied to
the relevant source-time appearance and form interval before it can narrow the estimate.

**MOVE-06 derived-evidence clarification — implemented November 14.** If the
independent badge bracket explicitly corrects an entry to OPPONENT, a recorded
PLAYER identity derived from that entry cannot reintroduce the rejected side in
Replay. Preserve both original records. Missing or ambiguous bracketing does not
justify discarding a recorded player identity. Both paired archives, reversed
ordering, a genuine player entry, and missing-proof controls cover this repair.

VIS-01: [post-charge policy](../../app/src/main/java/com/example/overdex/battle/observation/PostChargeRecipientWatchPolicy.kt)
and [tests](../../app/src/test/java/com/example/overdex/battle/observation/PostChargeRecipientWatchPolicyTest.kt).
VIS-02: [sequence capture](../../app/src/main/java/com/example/overdex/battle/observation/TerminalVisualSequenceWitness.kt),
[gate tests](../../app/src/test/java/com/example/overdex/battle/observation/TerminalVisualCaptureGateTest.kt)
and [recorded counterexamples](../verification/2026-11-11-terminal-visual-capture.md).
MOVE-01/02: [use evidence](../../app/src/main/java/com/example/overdex/battle/inference/FastMoveUseEvidence.kt),
[energy inference](../../app/src/main/java/com/example/overdex/battle/inference/FastMoveEnergyInference.kt)
and [energy tests](../../app/src/test/java/com/example/overdex/battle/inference/FastMoveEnergyInferenceTest.kt).
MOVE-03: [live pairing tests](../../app/src/test/java/com/example/overdex/battle/inference/RecipientAudioFastMoveUseTest.kt)
and [Replay pairing tests](../../app/src/test/java/com/example/overdex/battle/replay/ReplayRecipientAudioPairTest.kt)
cover both delivery orders and recipient replacement. Live capture cost/accuracy
for the new visual windows remains pending.

HP-01 is implemented in [the HP pixel reader](../../app/src/main/java/com/example/overdex/battle/observation/PersistedActiveHpBarWitness.kt)
with [recorded bright-effect regressions](../../app/src/test/java/com/example/overdex/battle/observation/RecordedObscuredHpEndpointTest.kt).
HP-02 is a Replay-only reconciliation in [ReplayHpTrack](../../app/src/main/java/com/example/overdex/battle/replay/ReplayHpTrack.kt),
checked against 294 unchanged original Articles and boundary counterexamples in
[ReplayContradictedHpTest](../../app/src/test/java/com/example/overdex/battle/replay/ReplayContradictedHpTest.kt).
MOVE-04 is presentation only in [ReplayFastMoveSchedule](../../app/src/main/java/com/example/overdex/battle/replay/ReplayFastMoveSchedule.kt).
HP-03 is the bounded [terminal watch](../../app/src/main/java/com/example/overdex/battle/observation/TerminalHpWatchPolicy.kt),
with [actual Tinkaton sequence tests](../../app/src/test/java/com/example/overdex/battle/observation/RecordedTinkatonTerminalHpTest.kt).
These checks preserve raw evidence and do not establish future live capture performance.

HP-04 has a recorded counterexample in the
[evening Moondrop review](../verification/2026-11-11-moondrop-1903-connection-review.md):
Stunfisk retains a thin red sliver and subsequently uses Mud Bomb. This is a
video-review rule and fixture-labeling constraint, not a claim that every
near-zero live frame has been classified correctly.

HP-05 is implemented in the [charged HP policy](../../app/src/main/java/com/example/overdex/battle/observation/ChargedImpactHpWatchPolicy.kt)
and its live caller. [Recorded Cramorant ordering tests](../../app/src/test/java/com/example/overdex/battle/observation/RecordedCramorantHpReferenceTest.kt)
and [ownership regressions](../../app/src/test/java/com/example/overdex/battle/observation/ChargedHpReferenceOwnershipTest.kt)
cover delayed and in-flight delivery. See [verification and acceptance limits](../verification/2026-11-11-charged-hp-reference-ownership.md).

### Preparation, completion and effects

| Rule | If… | Then… | Does not establish… |
| --- | --- | --- | --- |
| CHARGE-01 | A dedicated accepted stream preserves the shield-choice prompt. | Start the opponent’s Replay wind-up at the first shield prompt. Show “Opponent charging…” and ease the rise until a matching announcement within ten seconds. In Team Leader and Rocket practice, a shield decision can close the wait early. Use the observed prompt-to-announcement interval even when it is well under 9.5 seconds. If the announcement is unavailable, the prompt-only cue expires after an estimated 9.5 seconds or an earlier interruption. | The prompt does not prove shield expenditure, name a move, debit that move's energy or invent a completed strike. Generic shield text from an unrelated crop is insufficient. |
| CHARGE-01a — completed Replay, November 22 paired match | A later badge confirms the same continuous appearance during a charged move. | Keep the earlier preparation within that appearance. A switch or unresolved handoff bounds the estimate. | A repeated name cannot date the start of the charge. |
| CHARGE-01b — completed Replay, November 22 Pixel | A retained native frame near a recorded block contains the shield-choice prompt while the attacker is unidentified. | Show opponent preparation at the prompt’s capture time. Independently check the attacker at release. | The prompt alone establishes neither the attacker’s name nor shield use. |
| CHARGE-01c — incoming warning before depleted shields | A completed opponent charge has an earlier accepted incoming warning and a later depleted-shields status in the same uninterrupted exchange. | Start preparation at the warning. Show “No Protect Shields remaining!” on its own source clock. The immediately preceding blank OCR crop within one second may time the warning if both words match the native letter edges at their original positions. With HP-09e, a linked used-move banner missing its final letter can time the throw if the exact same actor and full move follow within one second. | A real shield choice retains CHARGE-01 timing. Status alone cannot establish an earlier warning, a block or a shield expense. A clipped banner cannot establish move identity. The Pixel 12:55 regression covers Surf. Other display scales remain unverified. |
| CHARGE-01d — repeated local banner | In standalone Replay, an earlier accepted banner exactly repeats the performer and move text linked to one named energy spend. Both readings have their own same-frame native crop and retained OCR. The same combatants stay in one uninterrupted charge within the four-second repeat window. | Use the earliest qualifying capture for the announcement, throw, sound and seek marker. Keep the canonical move name from the spend, even if both reads share a spelling error. Retain the original source time and link the earlier evidence to the same marker. | Never add a use, spend or hit. Keep preparation, shield, contact and ending times independent. A different appearance, another charge, a fresh preparation cue, a confirmed Fast Move, a later supported grade or an interruption prevents the join. Reviewed and paired timing keep their own rules. |
| CHARGE-01e — player QTE and native banner | A single uninterrupted player appearance has a linked Get Ready, a typed QTE and a grade. Exactly one equipped move matches that type. For an open sequence closed by a paired HP return, a blank OCR frame matches the native letter edges of every word in a separately recognized banner for the same trainer and move. | Finish the existing sequence at the matching frame. Use the other banner only as a lettering reference for this release. HP-09g separately checks contact timing. For a named repeat under CHARGE-01d, if the last Excellent frame shows clear sky in all the word positions and the next banner crop is confirmed within one second, estimate release halfway between those captures. Move the announcement, throw, sound and marker together. | Neither the grade nor the QTE type names a move alone. A failed letter comparison does not establish an empty banner. Keep the original spend and its clock. Never create an extra attack or energy debit. See [the two Rage Fists](../../app/src/test/java/com/example/overdex/battle/replay/RecordedPlayerChargeTest.kt) and HP-09f. |
| CHARGE-07 — presentation parked; use fixed view during parity testing | Replay has a supported player QTE or opponent shield-choice/incoming preparation, followed by a completed charge. | Ease into the larger player / smaller opponent framing, hold through the presentation impact, then ease back over 750 ms. Framing is separate from the attack action so its return does not add an attack. | An uncompleted preparation has only its existing bounded expiry, not an invented impact. New preparation, replacement, restart and Match boundaries stop stale framing. Decision timer and disappearing controls are supporting cues, not proof of a named move, damage or shield expenditure. |
| CHARGE-02 | A dedicated announcement/QTE reader accepts a qualifying phase cue from an already-preserved crop for the current Match, with valid source clocks and provenance. | It may prepare the bounded receiving-side HP watch immediately, before raw/accepted/typed publication completes, carrying the original crop reference and capture time. Continue the unchanged canonical evidence chain. | Scheduling is not an attack, impact, damage or faint. Recognition/receipt time cannot replace the source time, unknown text cannot supply a cue, and a stopped reader or ended Match cannot be reopened. |
| CHARGE-02a | The charged-impact capture has an eligible source frame. | Preserve the calibrated announcement strip from that same frame on the charged-impact capture cadence. Keep both crop records and their original source clocks even when OCR reads the announcement late. | A preserved crop supplies pixels for recognition. It does not establish a move, damage, or a faint on its own. |
| CHARGE-02b — protected OCR input | A persisted charged-impact announcement companion has a wide bright letter row, even if the ordinary visual ranker cannot separate it from the pale backdrop. | Give one of the nearby similarly shaped crops a bounded reserve ahead of ordinary blank/repeat selections. Log the selected crop ID and retain its original source time. | The visual rank is scheduling evidence only. Two reserve slots and a ten-second age limit are not a guarantee under arbitrary load. Native OCR must read the pixels before a named move can be published. No faint or finishing credit follows from this rank. Fixture: Vaporeon Hydro Pump, match `53f51f2d`, readable crops near 3:33–3:34 with a later blank. |
| CHARGE-02c — credit publication barrier | A recognized Match End closes new announcement intake. Already-admitted capture and OCR finish, and accepted move evidence and its derived Articles drain. | Only then evaluate finishing-hit credit on the complete source-timed ledger. With a later unresolved charged exchange, leave the earlier last-known attack uncredited. | Match End, faint, damage, and move credit are separate. A missing result or incomplete drain cannot authorize credit. Preserve late and unread evidence; a timeout does not create a move. |
| CHARGE-02d — unread move review | The completed recording lacks an identified move for a later charged cue, or the move-publication drain could not finish. | Flag the missing move for manual review in Replay Events. Preserve a trainer’s report separately with their author and chosen Replay time. | Never rewrite the crop, raw OCR, or Overdex attribution from trainer input. A reported move does not assert a KO unless the trainer explicitly reports that link separately. |
| CHARGE-03 | Early HP preparation lacks fresh pre-cue side-owned geometry, and that eligible geometry arrives before canonical delivery of the same cue. | Permit the canonical cue to retry preparation within its original source-time deadline and current appearance. A successfully opened window cannot renew on duplicate delivery or later QTE grades. | Later geometry from a replacement or after the cue cannot supply ownership. Missing/stale geometry, a newer phase, stop, resize or expiry does not authorize a longer search or an invented zero. |
| CHARGE-04 | The existing result reader preserves a complete `No Protect Shields remaining!` reading whose retained word geometry fits its official crop and excludes the capture-time overlay. | Reuse that reading for bounded player charge-camera HP preparation. Independently derive incoming-phase testimony from the unchanged raw reading and cited crop, retaining their Match and capture clocks. | It is not a result, shield expenditure, named move, impact, HP loss or faint. Other result-crop text cannot supply Get Ready or QTE grades. Newer blank/invalid outcome readings cannot consume an older valid prompt's episode. |
| CHARGE-05 | A charge completion was delivered before its earlier compatible incoming/Get Ready cue. | Keep the completed interval's witnessed closing time and tail when its beginning is resolved. Retire preceding incoming-prompt visibility at completion by source time, while preserving late historical cues and duplicate suppression. | Late delivery cannot reopen a full-length pause or hide supported post-charge Fast Moves. Do not match across an appearance boundary, conflicting/intervening phase, restart, Match end or the existing phase bound. A later new warning must remain eligible. |
| CHARGE-06 | A native announcement clearly names the independently known attacker followed by `used` and a partially readable move label; its typed Used cue has the same capture time, and the latest trusted incoming/Get Ready phase within 20 seconds agrees on direction. | Use this as attributed charged-use evidence in VIS-08 even when the exact move remains unknown. Cite the raw announcement, Used cue and phase with their original clocks; retain all the terminal sequence, last-survivor, identity, result and contradiction guards. | The correlated text and Used cue are not two independent attacks. A partial label does not identify a move, debit energy, supply measured damage, or by itself prove a KO. Missing/stale/wrong-direction phase, a conflicting performer, player intent or result alone is insufficient. |
| CHARGE-06a · completed Replay | Two announcement reads at different capture times in one charged exchange repeat the same player announcement. Its move text has at least seven normalized characters and lacks only the last letter of a single legal move equipped by the named player Pokémon. | Replay can name the existing charge at the first read and carry that name to a separately supported finishing hit. Retain both reads. | A repeated banner represents one use. A lone clipped read, an ambiguous owner or a result alone cannot establish this repair. |
| CHARGE-06b · equipped buttons in completed Replay | Two distinct native crops establish one physical button label on the same uniquely identified player appearance as a crop-backed, exact announcement of a different equipped move. The accepted energy spend cites that announcement, and the saved loadout already fills both slots. | Show the announced move in the other slot using the recorded energy cost when available. Keep the same controls on rewind and cite both label readings and the named use. | A single or reused image, a conflicting label or third move, ambiguous ownership, or readings across appearances cannot replace a saved slot. Correcting its label adds no tap, charge, damage, energy spend, or KO. |
| QTE-01 | The dedicated accepted QTE stream reads NICE, GREAT or EXCELLENT. | Replay may show that observed grade at its source time within the relevant QTE. | Do not invent unobserved grades, physical vibration, a named charged move or its finish. A lingering grade after completion must not reopen the QTE. |
| QTE-02 | The dedicated accepted QTE grade stream reads a complete NICE, GREAT or EXCELLENT, and normal opponent HP geometry was measured within five seconds before that image. | Prepare a bounded opponent charge-camera HP watch if Get Ready has not done so. Later grades support the existing phase without replacing its anchor/token or extending its deadline; an older delayed Get Ready cannot reset it. | The grade does not establish QTE onset, move name, impact, damage or faint. Stale/missing geometry or appearance, stop and resize boundaries cannot establish ownership. |
| QTE-03 | The player’s source-timed Get Ready opens a ten-second glyph window. If it was missed, a fresh whole-line NICE or GREAT from the player grade crop can open a three-second window measured from capture. Repeated grades cannot extend that charge. A grade captured within three seconds after a known close cannot reopen it. Two distinct frames in that window show the same complete, unobscured type glyph on a supported bubble. | Record one observed **type** with the original glyph crop and capture times. The four calibrated regions restrict the search. Close on charge completion, incoming attack, stop, or expiry. | Region, fill color, an estimated count or grade alone cannot establish type. The reading does not name a move or establish that it completed, spent energy, landed, damaged, or fainted a Pokémon. Overlapping Fire and Poison bubbles need not be individually countable. |
| QTE-04 · recorded observation and proposed counter | Within one player QTE, captured pop audio shows distinct attacks progressing through the same calibrated five-step pitch cycle. | Count separately supported attacks. Treat a confirmed wrap as supporting a run even if only a few video frames show it. When the cycle and both attacks are independently established, equal-pitch endpoints can bound at least one cycle. | One compound sound can have repeated peaks. Same pitch or greater loudness alone cannot supply another pop or a full cycle. Simultaneous identical notes, missing audio and competing sounds may leave the exact count unknown. The offline waveform counter subtracts a fitted attack before checking for another. It supports 22 ordered attacks in both copies of the Excellent Grass QTE, with four wraps. The trainer inventory suggests 23, leaving one unaccounted for by the audio. Uncollected Normal and Grass yield zero candidates. Exact live counts and collected Normal remain unverified. |
| QTE-05 · recorded hypothesis | During a player bubble sequence, well-separated battlefield landmarks enlarge together relative to the same charge’s pre-grade view. | A step in scale is a candidate for an inferred grade. One collected Gallade Leaf Blade clip stepped up at Nice, Great and Excellent. An uncollected Leaf Blade control stayed near its starting scale. | A held-out test hid the lettering and distinguished all three grades on Dragon Pulse, but measured Great on one visibly Excellent Brutal Swing frame and abstained on the sampled Excellent Poison Fang frames. Four uncollected sequences produced zero false grades across 161 scored frames. Treat zoom as corroboration. Zoom alone currently supplies no recorded grade or damage. |
| QTE-06 · source-reviewed bubble motion | A calibrated recording of an independently established player charge shows type glyphs at bounded screen positions before the release. | Draw the observed discs in screen space. Interpolate short movement only when neighboring samples show the same disc. Use the source’s first visible and first clear frames for entry and exit. | A missing sample may leave a gap. The review creates no move, grade, tap, pop count, damage, or archived witness. Geometry or type that contradicts the charge is excluded from the decoration. |
| SHIELD-01 | A valid side-specific shield baseline exists and a later source-ordered count decreases. | Record the expenditure; a 2-to-0 gap represents two usages with unknown individual instants. | An initial count of 1 does not timestamp a use. Repeated counts or a noisy increase followed by the old value do not spend again. |
| SHIELD-02 · retained Replay visual | A verified source crop within five seconds of one attributable incoming charge shows the native centered Protect Shield facet, with the same appearances and no intervening release or observation boundary. | Draw the player shield from the first readable retained panel, even before an attack effect can animate. Preserve dense near-release strips and bounded earlier samples already captured by the announcement reader. Cite the panel and move; the independently measured count keeps its own clock. | Pink pixels, a shield-choice prompt, expected lethal damage or an unchanged HP bar alone do not prove a shield. Keep native counts and timestamps immutable. This is a Replay-only path. |
| SHIELD-03 · sided Replay text | An exact `BLOCKED!` reading from a dedicated HP-text witness follows one named completed opposing charge within 4.5 seconds. The active pair remains the same, and there is no intervening charge, phase start, or connection/reset boundary. | Animate protection at the existing Replay impact of that charge. Keep the later text as cited evidence and withhold KO credit from that charge. | An unsided word still uses the original tighter association. Lingering text is not the impact clock, does not decrement shields again, and does not by itself prove the timing of any other shield. |
| SHIELD-04 · batch attribution in Replay | A stable sided 2-to-0 count brackets exactly two uniquely owned completed opposing charges. Each has a different exact native “Blocked!” read before competing action or appearance change, and neither recipient's block can be explained by Disguise. | Associate one spend with each exchange and cite both count Articles and its separate block reading. Animate protection without changing the recorded count or using the late text as its landing clock. | The count alone, one repeated text frame, an ambiguous additional charge, an interruption, or a Disguise block cannot establish both spends. |
| SHIELD-05 · retained result-probe image in completed Replay | An exact native `BLOCKED!` reading cites its own source-timed result-probe crop. The crop contains the Protect Shield's perforated panel, and one already-resolved named charge with a retained same-frame announcement explains it with both appearances held through impact. | Show the receiving side's shield in the same charged exchange. Cite the probe, block reading, announcement, and completed charge. This works for older saves that recorded a completed charge without an energy-spend observation. | A bare block word, an unrelated pink effect, a conflicting charge or a change of active pair cannot identify this shield. The first retained panel frame can follow the first visible shield. It does not supply another resource spend, damage tick, or faint. |
| SHIELD-06 · source-reviewed receiving shot | A calibrated original recording brackets the visible shield selection, named release, receiving shot and ordinary-control return. The retained incoming prompt and SHIELD-05 evidence link the review to one uninterrupted exchange between the same appearances. | Use the reviewed frame times for the shield entering and leaving view, the projectile contacting the shield, the later block caption, the camera return and the return of controls. Treat both views of the panel as one defense. | Visual cues leave the original charge and block clocks, damage, resource counts and KO decisions with their own evidence. A change of appearance, competing charge, interruption or missing original panel leaves Replay on its ordinary evidence path. |
| SHIELD-07 · earlier named panel in completed Replay | A verified earlier image shows a native Protect Shield and its overlapping banner glyphs agree with a later exact named release, with stable attacker and recipient appearances in the same charge. | Treat the two saved frames as one shielded attack with their separate capture times, including when the move is catalogued or has an independently accepted same-banner energy spend. Seek to the earliest frame proving the name and panel. Where reviewed original video brackets the choice, release, block, icon loss, splash and control return, render each on its own clock. Use the observed panel bounds and hide an opponent rail only inside its reviewed absence. | A shield-only image, name-only image or conflicting charge cannot join the two. A separate later faint of the attacker can follow the shielded hit. The panel supplies no damage tick, second shield spend, or credit for killing the defender. |
| SHIELD-08 · estimated shield intervals in completed Replay | A confirmed single opponent spend has a centered, small pending segment that agrees with the same defender’s ordinary HP and the next centered outline. For a player 2→0 gap, exactly two uninterrupted identical incoming releases against the same appearance each have a native choice prompt. One has a sided BLOCKED! and a matching HP gap, the other has the corroborated centered segment. | Align the projectile and shield to the small centered change. In the paired case, only transfer the other throw’s flight duration if the estimated hit fits the gap before the caption. Seek to one marker per supported spend, retaining the original count clocks. Estimate the player’s panel onset from a bounded motion peak after the prompt, otherwise use panel or release. Opponent rise and panel fade are display estimates. | A prompt, phone movement, tiny HP change or count gap alone cannot assign an attack. Keep ambiguous counts grouped. Exclude Disguise, resets, interruptions, competing releases and handoffs. Preserve reviewed timings. Regression cases include the Dec 21 Pixel draw and Dec 6 Disguise control. |
| CHARGE-08 · source-reviewed final reception | A calibrated original recording shows the incoming no-shields prompt, a named release, a complete orange HP segment, and the final departure. The retained prompt, banner and aftermath refer to the same attack and appearances, and the saved evidence independently awards that named attack the KO. | Time the projectile, orange trail, body contraction and departure effect separately. Preserve the measured width of the orange segment and close the ordinary controls through the final exchange. | Frame review cannot award the KO, manufacture a shield or measured HP tick, create another projectile at the later cry, or move the saved evidence clocks. Missing attribution, a competing charge, a changed appearance, a concession or an interruption leaves ordinary Replay evidence in charge. |
| CHARGE-09 · source-reviewed living reception | A calibrated recording, a crop-backed named player charge, and complete measurements on either side of a retained impact crop establish one hit against the same living recipient. | Time the brief return of ordinary controls, preparation caption, captured grade, camera, damage trail, strike and recovery separately. The visible live portion stays on screen while the trail fades. The later archive reading of the same final HP does not replay the damage. | A conflicting shield, faint, interruption, competing charge or changed appearance rejects the review. A reviewed grade supplies presentation timing. It does not create a grade observation, affect energy or KO credit, or change archive timestamps. |
| CHARGE-09a · source-reviewed HP visibility | The original recording shows either whole HP bar separately from its Pokémon during the reviewed player charge. | Use each bar’s own visibility windows. A bar can clear during the minigame or return ahead of its Pokémon. | Visibility is presentation evidence. Showing or hiding the bar creates no HP reading and cannot prove a hit, shield or faint. Missing visibility data keeps the ordinary display. |
| CHARGE-09b · source-reviewed HP path | The original recording supplies complete bar bounds at source times for the same side of an established charge. | Move that side’s bar in the viewport at the recorded center and size, separately from sprite zoom and camera motion. Interpolate between nearby complete samples inside the same visibility window. | Geometry supplies no HP value or outcome. Hidden intervals and long gaps suspend placement, and the ordinary position remains available when the bar is visible. |
| CHARGE-09c · archived block and HP placement | An exact native `BLOCKED!` word lies directly above a co-timed complete outline and compatible numeric HP reading. One named charge explains the crop, and both appearances remain established. | Place the recipient’s bar at the saved outline. Two independently confirmed shield images bracketing an earlier compatible outline may extend that placement through a short stationary span. Show its corroborated living fill as an estimated display value within that span. | A centered outline alone carries no side. Hold the recorded HP, damage and knockout clocks separately. Conflicting geometry, ownership, damage or another phase blocks the extended span. |
| CHARGE-09d · local block callout | The retained word above the recipient’s HP bar has its own source time. A second original crop can independently corroborate the same glyphs. A calibrated video review can establish the first readable and first clear frames. | Draw `BLOCKED!` above the recipient’s bar. Preserve its measured lifetime across shield clearance, camera reset or the next preparation when the recipient is still the same appearance. The attacker’s sprite and HP rail each use their own reviewed out-of-frame period. | A shield-only crop supplies no word, and a bar without text supplies no clearance. With sparse archived positives, show only the supported span and a brief readable-frame hold. These visuals supply no second attack, shield, damage or knockout. |
| CHARGE-09e · source-reviewed opposing living hit | A source-aligned recording shows an incoming charge, a shield choice that closes without a block, a named release, and a living impact. The archive independently supplies the named move, both established appearances, and complete compatible HP evidence on either side. | Time the incoming message, choice, release, camera, projectile, impact and control return separately. Display the supported HP change at the native impact until the original measurement takes over. | A shield choice supplies no shield expenditure. A confirmed defense, faint, competing charge, interruption or changed appearance rejects the living-hit review. Preserve both the original move and HP clocks. |
| CHARGE-09f · source-reviewed opposing hit with a replacement | A named opposing release and an independently resolved player count faint are joined by a recipient-specific charge phase. The same complete bar changes from living to orange-only to empty, with consistent shield evidence. | Show the supported hit and faint as one exchange. A calibrated recording can time the shield choice, attack, HP rail, loss of the team ball, contraction, departure and replacement picker independently. | A living remainder, shielded hit, competing attack or changed appearance withholds credit. Preserve the archived release and faint clocks. An empty outline after impact supplies no exact first damage time. |
| CHARGE-10 · shortened Replay flight | A completed generic charged animation would end before the next supported Fast Move can begin. Both appearances remain stable and the charge has no source-timed contact, shield or finishing association. | Leave up to 120 ms at the visible endpoint before the existing cutoff. The following Fast Move starts on its own schedule. | The endpoint is presentation timing. It supplies no measured reception, HP loss, energy or finishing credit. Preserve separately established contact and the existing appearance-change cutoff. |
| CHARGE-11 · source-reviewed shielded release and handoff | An exact completed player charge, its independently accepted block, stable appearances, and the next accepted opposing charge agree with a calibrated original recording. | Use the recorded opening, targets, grade, visible projectile and panel intervals, and incoming cue. Hold ordinary controls through a direct handoff. When the recorded block text stays above the returning recipient bar, follow that bar and use the text’s own clear frame, including when the next shield prompt is visible. | The bar and label supply presentation geometry and timing. Resource counts, measured HP, attack evidence, and finishing decisions keep their existing sources. Missing ownership or conflicting defense leaves ordinary Replay available. |
| STAT-01 | An accepted stat-change sound has exactly one compatible, attributed named charge in the six-second source-time window. | Attribute the observed change and target side with both sources. Retract that side/name assignment if later evidence introduces another compatible move. | A move's possible or guaranteed reference effect alone is not an observed change. Timing proximity must not choose between competing candidates. Preserve the original cue and any revision. |

These implemented paths are scoped separately: CHARGE-01/QTE-01 describe Replay
interpretation, SHIELD-01 describes Replay markers from accepted counts, and
STAT-01 describes live inference consumed by Replay. Sources/checks:
[Replay announcement cues](../../app/src/main/java/com/example/overdex/battle/replay/ReplayAnnouncementCues.kt),
[repeated banner controls](../../app/src/test/java/com/example/overdex/battle/replay/ReplayRepeatedBannerTest.kt),
[Pixel 12:55 release checks](../../app/src/test/java/com/example/overdex/battle/replay/RecordedChargeReleaseTest.kt),
[charge-focus tests](../../app/src/test/java/com/example/overdex/battle/replay/ReplayChargeFocusBoundaryTest.kt),
[QTE tests](../../app/src/test/java/com/example/overdex/battle/replay/ReplayQteProgressTest.kt),
[shield marker code](../../app/src/main/java/com/example/overdex/battle/replay/ReplayEventMarkers.kt)
and [tests](../../app/src/test/java/com/example/overdex/battle/replay/ReplayEventMarkersTest.kt),
[stat inference](../../app/src/main/java/com/example/overdex/battle/inference/StatChangeInference.kt)
and [stat tests](../../app/src/test/java/com/example/overdex/battle/inference/StatChangeInferenceTest.kt).
For QTE-02, when Custody accepts a grade crop, the [grade reader](../../app/src/main/java/com/example/overdex/battle/observation/QteGradeReadGate.kt)
can inspect it immediately, even while earlier evidence is being published.
Keep the original crop ID and capture clocks. The later broadcast and a reader
restart must not trigger duplicate reads. Phase cues still permit a bounded
lookback. Only a qualifying grade with a recent opponent bar can prepare the
impact search. See the [blocked-publication and restart check](../../app/src/test/java/com/example/overdex/battle/observation/DirectGradeCropTest.kt).

QTE-02 is live measurement scheduling in [ChargedImpactHpWatchPolicy](../../app/src/main/java/com/example/overdex/battle/observation/ChargedImpactHpWatchPolicy.kt),
with [delayed-cue and deadline tests](../../app/src/test/java/com/example/overdex/battle/observation/ChargedImpactQtePreparationTest.kt).
CHARGE-02/03 are early live capture scheduling in
[AcceptedChargeCapturePreparation](../../app/src/main/java/com/example/overdex/battle/observation/AcceptedChargeCapturePreparation.kt)
and the same HP policy, with
[blocked-publication evidence-chain tests](../../app/src/test/java/com/example/overdex/battle/observation/PersistedAnnouncementEarlyChargePreparationTest.kt)
and [recorded-delay/geometry-retry tests](../../app/src/test/java/com/example/overdex/battle/observation/EarlyChargeHpPreparationTest.kt).
See [early preparation verification](../verification/2026-11-11-early-charge-hp-preparation.md)
for the original 2.729-second post-recognition delay, passing test/build checks,
verified Moondrop installation and pending live acceptance. This path does not
remove queued OCR delay. The subsequent
[result-crop prompt review](../verification/2026-11-11-outcome-shield-hp-preparation.md)
establishes the second evening match's missing preparation routing and the
separately scoped CHARGE-04 reuse. It does not establish a recovered final faint.

CHARGE-06 is implemented by the shared terminal resolver and Replay source
adapter. The first 19:03 match's original `Ninetales used Weather` reading now
supports the final player Gourgeist faint when combined with separately labeled
video appearance measurements. Original archives without those measurements
remain unresolved. See the [partial-charge finish verification](../verification/2026-11-12-partial-charge-finish.md).

### Match boundaries and result support

| Rule | If… | Then… | Does not establish… |
| --- | --- | --- | --- |
| START-01 | Any registered countdown glyph (3, 2, 1, GO) is accepted for this attempt. | Start the match once at the first qualifying observation’s capture time. | A numeral establishes countdown progress. Only a GO reading witnesses GO itself. |
| START-01 — Replay countdown | Two distinct, correctly ordered numerals in the same attempt support the same one-second cadence on the capture clock. | Reconstruct the missing beats and label GO estimated. Repeated reads of one glyph add no second anchor. | Each frame establishes that the glyph was visible then. Its exact onset may be earlier. |
| START-02 | A battle event is witnessed even though the countdown was missed. | Open the match at the observed event, keeping its source. The last opponent’s independently established second cry can resolve its faint when no GO was recorded. | The first observed battle event can be later than the true opening. Pre-battle setup, reader availability and unclassified crops or audio alone do not establish a battle event. |
| START-02 — Charge fill | The only possible start evidence is an increase in charge-button fill. | Keep the source reading and wait for a qualifying battle observation. | Shading on the VS screen can look like rising energy. An isolated rise cannot date either combat or GO. |
| START-03 | The current capture session accepts Match Start and reaches active battle while Droidball was left closed. | Open Droidball once for that Match, including the hidden-shell transit handoff when the source start is newer than that journey. | This does not start capture, create a Match, or repeatedly override a later manual collapse. Old sessions, stopped capture, Replay and newer return navigation cannot trigger it. |
| END-14 | Eligible result music and independent result testimony occur in the same Match within the source-time window. | Record agreement or disagreement. Before resolution, music may wake bounded result-text reading. | Music alone does not create or amend Match End. A conflict must not silently replace the observed result, and a result does not identify concession versus elimination. |
| END-15 | A result phrase from the current attempt has been confirmed while older battle evidence is queued. | Publish one Match End at the result crop’s source time. Continue processing accepted evidence and its derivations until the queue drains for the archive. | A delayed switch keeps its own capture time and cannot move the battle boundary or create another result. |

Sources/checks: [BattleInterpreter](../../app/src/main/java/com/example/overdex/battle/interpretation/BattleInterpreter.kt),
[countdown fallback](../../app/src/main/java/com/example/overdex/battle/inference/CountdownMatchStartInference.kt),
[Match interpretation tests](../../app/src/test/java/com/example/overdex/battle/observation/MatchInterpretationTest.kt),
[fallback tests](../../app/src/test/java/com/example/overdex/battle/inference/CountdownMatchStartInferenceTest.kt),
[result-music corroboration](../../app/src/main/java/com/example/overdex/battle/inference/ResultMusicCorroboration.kt)
and [its tests](../../app/src/test/java/com/example/overdex/battle/inference/ResultMusicCorroborationTest.kt).
START-03 implements the trainer's November 11 instruction in
[DroidballSessionPresentation](../../app/src/main/java/com/example/overdex/battle/observation/DroidballSessionPresentation.kt)
with [custody-to-session tests](../../app/src/test/java/com/example/overdex/battle/observation/DroidballMatchStartPresentationTest.kt).

### Open items found during this audit

- The requested last-Pokémon-recall trigger for result-music listening is still
  a proposal. The current [listening gate](../../app/src/main/java/com/example/overdex/battle/audio/ResultMusicListeningGate.kt)
  permits an established enabled battle and a bounded result grace; END-14
  does not claim that listening is already narrowed to a recognized recall.
- Inactive-card HP still has recorded false positives, and switch-lockout
  recognition remains missing. OBS-02's scheduling completion is not validation
  of the underlying reader's pixels.
- General body/hand recognition remains unfinished. VIS-08 implements bounded
  compound terminal inference from qualified particle/appearance measurements;
  it does not cover every Fast Move ending or establish fresh live acceptance.

## Adding the next batch

User direction, November 11: note useful if/thens encountered during ordinary
work, including events that support one conclusion but not another. This is the
ongoing collection place; no separate repository or second list is needed.

Keep new trainer wording with its date. For each meaningful relationship, record
IF, allowed THEN, what does not follow, scope/counterexamples, source links and
status. Reuse an existing ID when refining a rule instead of duplicating it.
Distinguish implemented behavior, proposed requirements, unresolved questions
and live acceptance. Do not treat every code branch as a battle fact or expand
every small discovery into a full audit. New notes do not authorize changing app
behavior or archived observations. Continue using
[battle-event-rules.md](battle-event-rules.md) for the dated current-code audit.


## Replay Fast Move certainty and stored energy

| Case | Supported claim | Limit |
| --- | --- | --- |
| A late accepted Fast Move use corroborates the same beat by capture time and appearance. | Show one witnessed use with its sources. An estimated animation or landing time is a separate label, not an inferred occurrence. | A confirmed equipped move or repeating rhythm alone does not prove every intervening attack. |
| Settled source HP profiles isolate one reception where Replay previously forecast beats. | Show **Hit observed**, with the supporting HP Articles. Keep a name carried over from rhythm labeled inferred. | Do not invent independent move identification, extra Fast Move energy, or KO credit from rhythm. |
| Get Ready hides the opponent bar before the normal settling check for a predicted player attack. | Omit the predicted animation if the same move dealt measurable damage in this exchange, yet the bar stays level through a clean post-impact outline and a later reading beyond ordinary timing jitter, both before Get Ready. | Keep recorded attacks. Pending damage, a changed bar, or a missing follow-up prevents this shorter check from ruling out a prediction. |
| An identified Fast Move provides gain or a charged move spends its own cost. | Keep one balance per fighter, capped at 100; discard any gain above the cap. On each charge control, show the number of whole uses that balance can afford, with a darker partial layer toward another attainable use. | The controls share the balance; their ready counts do not add together. An uncertain balance shows a range and draws only its supported minimum. |

### Native player Charge Move controls: fill height versus stored energy

| Rule | Observation or inputs | Supported use / limit |
| --- | --- | --- |
| ENERGY-01 — one layer per use | Read the fill separator on a known button. One full layer represents that move's energy cost, not the cap. Both controls share one balance, capped at 100. | Apply cost × (completed layers + measured fraction) across all legal layer counts, carrying pixel tolerance. A 35-cost move at 100 has two full uses plus 30/35 of a third layer, not three ready uses. Different known costs on the same stable source frame can narrow that estimate. Never add the two buttons or pick a layer just because it agrees with counted energy. This is an offline comparison, not an automatic live or Replay energy correction. |
| ENERGY-02 — corroborating Fast Moves | The player fill-step reader sees an upward step and confirms it on a later frame. | Keep it as supporting evidence, alongside independent impact evidence. Both controls moving can be one gain. Wraps, spends, switches, camera transitions and capture gaps can break the comparison. At cap, attacks can continue without fill growth: no step is not proof of no attack. |
| ENERGY-03 — rim at the cap, player-reported | Sean reports that the bright white outline can disappear with a partially filled later layer at 100 energy. | Treat this as a candidate saturation cue only while the same controls and player appearance are still visible. Cross-check both controls, prior fill/energy and subsequent spend. A missing rim can also come from a press, fade, changed layout, occlusion or unreadable pixels; alone it does not mean 100, zero or a charge release. The experimental height reader currently requires a bright rim to locate the button and otherwise reports UNKNOWN_RIM. No automatic cap rule is implemented; validate on a saved cap interval with a below-cap control. |

See the [offline dual-cost check](../verification/2026-10-23-charge-fill-height.md) and
[experimental live height witness](../verification/2026-10-23-live-charge-fill-height.md).

## Versioned charged/Fast Move timing — checked November 12, 2026

Source: [official 2026 battle-system explanation](https://pokemongo.com/en/news/pvp-updates2026), with [June 23 rollout scope](https://pokemongo.com/news/pvp-updates-competitors-cup-2026). The updated PvP system resolves charged effects before Fast Attacks completing during the charged sequence. Team Leader/Rocket parity is not established by these sources.

| Rule | If… | Allowed conclusion | Does not establish / status |
| --- | --- | --- | --- |
| TIMING-01 | Independent evidence establishes a Fast Attack already in progress across a charged sequence in a verified applicable ruleset. | Preserve its initiation separately from its eventual impact; a visible charge boundary does not by itself disprove that attack. | Do not invent a Fast Move from a later faint or assume every mode/version shares the same ordering. External timing rule is sourced; exact observation-to-impact association remains separately testable. |
| TIMING-02 | A Pokémon disappears immediately after its own charged attack is shielded, with independently supported pending opposing Fast Move evidence. | Consider a pending Fast Move KO and perform bounded side-appropriate follow-up checks, retaining original clocks and competing explanations. | The shield, charge animation or disappearance alone does not prove zero HP, identify the finishing move, or establish the damage-resolution order. Proposed recognition scheduling; not implemented by this documentation. |
| TIMING-03 — official 2026 battle update | The updated Trainer Battle rules apply to the match and an attack completes on a turn. | Pokémon GO describes damage resolving at the end of that turn, alongside energy; switches resolve before damage, and charged damage/effects precede Fast Attacks finishing during the charged sequence. Retain those as versioned game-rule context for attribution. | This does not timestamp a rendered HP transition, establish the exact ruleset in an older match or other mode, prove a candidate move was performed, or decide ambiguous captured events. Source: https://pokemongo.com/news/pvp-updates2026?hl=en . |
| TIMING-04 | An incoming charge has a saved named announcement and the same two appearances remain on screen through a complete receiving bar with “BLOCKED!” above it. | Close the shield sequence at the captured block. Subsequent distinct ordinary HP drops can support separate Fast Moves. | The shared center crop alone cannot assign a side. A living sliver before the block cannot date a later faint. |
| TIMING-05 | After a verified block, ordinary damage resumes. A known player Fast Move is audible under the opponent’s independently localized departure cry, and a later team count confirms that appearance fainted. | Replay can land the Fast Move at the cry and credit its owner when competing moves and surviving HP have been ruled out. Retain the original clip, cry and count clocks. | The clip start and the reference excerpt are not measured impact times. A living return, an unassigned side, or just the sound of the cry is insufficient. |
| TIMING-06 — live finishing credit | A named faint and its attacker’s last supported hit belong to the same exchange. For a departure right after shielding, prefer a sided, localized cry with a distinguishable attacking move in the retained audio. | Publish one credit linked to the existing faint as soon as both sources arrive, in either order. Keep the cry onset for presentation and the later confirmation and publication clocks for review. | A shield or cry alone cannot identify the attacker. A living return, unresolved sound overlap, or another plausible finishing hit leaves the credit open. Late contradictory evidence can withdraw the link. |
| TIMING-06a — completed Replay | GO was missed, but the archive independently establishes combat. | Use the battle badge boundary to limit the participant and audio search. | GO remains unknown. |
| TIMING-06b — completed Replay | An exact incoming charge announcement, zero shields, a damaged recipient identified by its native badge, and distinct entrance and departure cries agree. The complete departure waveform begins within five seconds of the charge, the recipient impact phase was sampled, and the loss follows. | Credit the unique attacker at use and show the faint at cry onset. | Impact time is inferred. A living return, later surviving HP, competing attack, shield, or concession evidence withholds this credit. |
| TIMING-07 — move selection | A completed, unshielded charge has evidence tying its impact to the faint, and no subsequent supported opposing Fast Move can account for it. | Credit the charged move. When a later received Fast Move is supported, evaluate that occurrence for the finish instead. | Missing audio, a predicted Fast Move, the team’s moveset, and the match result cannot supply a missing attack. |

Trainer observation: the November 12 11:38 Pixel recording shows Sneasel disappearing immediately after Camerupt blocks Foul Play, described as falling over from fright. Preserve that visual report separately from the trainer’s proposed damage-before-charge explanation. See [recording review](../verification/2026-11-12-pixel-1138-review.md). Future entries should record source, checked date, applicable modes/version, observable cues, permitted inference, counterexamples and implementation/test status; do not merge old mechanics guides into current rules without checking scope.

### Diagnostic replay clocks (2026-11-12)

| ID | If | Then | Limits / status |
| --- | --- | --- | --- |
| REPLAY-DIAG-01 | A diagnostic harness replays accepted archive evidence through inference that uses publication/receipt grace. | Preserve archived capture clocks **and** `recordedAt`, raw IDs, evidence references, and relative custody order; compare derived content with newly assigned UUIDs normalized. | Publication time is not custody-arrival time. These archives do not preserve exact arrival cadence. New host-clock diagnostic submissions must not be mixed into the preserved input as duplicates. Confirmed by the processing-profile harness: replacing publication clocks changed Fast Move support/fusion between repetitions. This is a harness rule, not a new battle-event inference. |

Evidence and reconstruction limitations:
[processing bottleneck measurements](../verification/2026-11-12-processing-bottleneck-measurement.md).

### Exact faint-history reuse (2026-11-12)

| ID | If | Then | Limits / status |
| --- | --- | --- | --- |
| PROCESS-FAINT-01 | Within one Match, the same resolver receives the same side and complete ordered observation values, including source clocks, conflicts, geometry and confidence where used. | Reuse its previously computed result; each consumer retains its own evidence ownership, filtering and recovery state. | Matching IDs, row counts or hashes alone are insufficient. Changed inputs, a different resolver or side must not reuse that result. Eviction only causes recomputation. This is a processing equivalence rule, not new faint evidence or permission to weaken recognition. Covered by `FaintHistoryCacheTest` and cached/uncached archive comparisons. |

### HP baseline handoff (November 12, 2026)

| ID | If | Then | Limits / status |
| --- | --- | --- | --- |
| HP-HANDOFF-01 | A normal battlefield HP sample is the first after startup/reset and is discarded instead of seeding a fresh detector baseline. | The next lower sample may become the baseline, losing the first observable damage step even though both HP measurements are archived. | Verified with Pixel 14:47 opening samples and the current startup gate. This does not justify using charged-camera samples as Fast Move evidence or inventing moves in old archives. Implemented: the first normal sample seeds a fresh baseline without emitting a tick; charged-camera samples remain excluded. Startup, camera-return and appearance-boundary regressions cover this handoff. |

Evidence: [first Turtonator hit trace](../verification/2026-11-12-pixel-1447-first-hit-trace.md).


### Phase-scoped reader delivery (November 12, 2026)

| ID | If | Then | Limits / status |
| --- | --- | --- | --- |
| READER-PHASE-01 | A pre-battle or result reader's assignment is inactive. | Its content lane should not deliver unrelated battle articles merely for that reader to reject. A separate phase controller retains the transition cues needed to rearm it. | User requirement; routing/lifecycle remedy under investigation. Existing downstream filters avoid recognition work but do not avoid SharedFlow wake-ups. Legitimate queued pre-battle evidence retains its capture-time phase; it must not authorize reading fresh battle images as team selection. |
| READER-PHASE-02 | The Choose Your Party reader receives battlefield text such as SUPER EFFECTIVE. | Investigate capture gating, stale ownership, or wrong crop delivery; never accept it as team-selection evidence. | User-provided negative case. Not proof of which failure occurred without the source crop and capture clock. |

### REPLAY-WINDOW-01 — Playback time versus retained evidence

User preference (2026-11-12): Match Replay need not play idle time before Match
Start or after the Match. Preserve pre-match team/VS evidence and late-recognized
in-match evidence for reconstruction without extending the visible playback
window to their processing/archive timestamps. Retain the finishing battle
sequence within the selected boundary; trimming playback does not authorize
removing source Articles, changing capture timestamps, or dropping listener work.
Status: requested playback behavior; current implementation coverage not audited
in this listener investigation.

### REPLAY-WINDOW-03 — The result animation follows its own frames

A calibrated original recording can establish when the arena darkens, when it
is black, when the result field replaces it, and when the first result caption
is visible. A retained caption crop and its agreeing result give the review a
source anchor. Let these frames drive the seekable CRT transition. The fade can
overlap the last departure particles. Keep the saved result and finishing
credit on their own clocks. A blackout is compatible with a KO and a
concession. A missing transition frame leaves its timing unknown.

Live capture can also retain the surrounding brightness samples and the source
times of a contiguous blackout and a corroborated return to light. Use them
for the fade and return only if a separately witnessed result follows and
there is no supported intervening return to combat. A hard cut can open a
blackout with no measured fade. A sampling gap or unresolved outcome leaves
the existing playback in charge. The automatic path shows the result text at
its witnessed crop time. An earlier flash needs its own visual evidence.
Returning from a measured blackout can briefly wake the existing urgent
caption crop reader so it has a chance to see that flash.

If the reviewed recording shows the caption clearing, a reward appearing, and
the caption returning, play those beats at their separate times. Use the
accepted result and its retained crop as the provenance for the reviewed
ending. A visual beat past that crop also requires a corroborated embedded
recording clock within the checked alignment. That extension applies to
the result animation and leaves combat and result testimony on their own clocks.

### REPLAY-WINDOW-02 — An already credited finish need not wait for optional review

If the original saved match has an agreeing result, a final faint, and a valid
named finishing-hit credit that ordinary Replay accepts for that same appearance,
the saved ending is playable while optional audio and image checks continue. Green
means the ending can be played, not that all review work has finished. Keep the
existing hold for unresolved endings, pending move publication, withdrawn credit,
last-attack fallback credit, and finishes reconstructed only during Replay. Do not write any review findings
back to the saved Timeline. The Cradily/Rock Tomb finish at GO + 2:54 in
`b471f38f` is the confirming fixture; its saved finish predates the lengthy audio pass.

### Cry sequence and KO credit — proposed rules, recorded pilot November 12

Trainer proposals: “the fast or charge move performed immediately preceding a
battle cry for reason of fainting should be attributed to the KO”; two different
opponent cries in succession should put the preceding player move under
consideration. Subsequent refinement: “match time elapsed and number of cries
in succession would probably tell us why a pokemon cried”.

[Recorded experiment](../verification/2026-11-12-cry-sequence-experiment.md):
two preserved audio/video recordings, eight visually reviewed faint moments,
and ordinary player/opponent switches. This is an offline pilot, not a live
recognition accuracy claim or implemented inference change.

| Rule | If… | Permitted conclusion | Limit / counterexample |
| --- | --- | --- | --- |
| CRY-01 — proposed | A faint is independently established and a compatible attacker/target damage event precedes the matching victim cry. | Consider that damage-producing move for KO credit, retaining source-time and appearance evidence. | Last animation/banner alone is insufficient. Pending Fast Move damage can straddle shield/charge sequences; the cry time is not necessarily the damage time. Do not invent a missing attack. |
| CRY-02 — shortcut contradicted | Two different opponent species cries occur close together. | Open a bounded transition/identity check. | 1605 recording: Swampert entry at 97.740 s and Abomasnow entry at 101.217 s are an ordinary switch, with Swampert later returning alive. A 3.477 s gap overlaps confirmed KO-pair gaps of 2.240–4.970 s. This pair does not itself prove a faint. |
| CRY-03 — implemented candidate; device trial pending | Source-ordered cry history has an established active species, then its cry repeats before a different species enters. | Treat the repeated active cry as a departure/faint candidate for corroboration. Match phase can distinguish opening entries. | In the non-mirror pilot this marked four reviewed faints and did not mark the two ordinary switches. Roster-to-side mapping came from video; missed cries, mirror sides and other cry contexts remain unvalidated. A final KO need not have a replacement cry. Elapsed match time alone does not distinguish mid-battle switches from KOs. |
| CRY-06 — player forced replacement in completed Replay | A preserved native player prompt reads “Switch in a new Pokémon?” or another exact phrase accepted by the replacement reader. The established outgoing player Pokémon gives a localized non-mirror cry before the prompt; a confirmed different player send-in follows it. The short source-time windows on each side are checked separately. | Use the prompt as a by-time for one faint without requiring a ball-count drop or an empty-HP measurement. Count evidence, where present, must not produce a second faint. | A regular swap, shield screen, interrupted observation attempt, continued living HP, or contradictory count is not this sequence. A confirmed forced replacement does not name the attack, prove its impact, spend a ball in the source archive, or measure exact faint time. Nov 23 17:32 Golbat: cry +28.064, first verified prompt +29.416, Gallade entry +32.333. The saved reader runs only in preparation, not during live observation or playback. |
| CRY-06 — complete damage color and a localized departure cry | A side’s established active Pokémon has a whole bar with orange damage, zero live columns and zero unexplained columns, followed within two seconds by its localized cry. One native ball or two independently named earlier losses establish it is the last conscious teammate. | Resolve one faint at the cry onset, even before results. The final native count can remain one. Keep the orange frame as the measured reception and evaluate the attacker separately. | A mirror cry, an entrance, later surviving HP, a contradictory result or a living replacement prevents terminal credit. For a nonfinal departure this path additionally requires a matching recent live fill and a corroborated replacement within three seconds. A block or competing use can leave the faint recorded with its attack unresolved. Covered by `RecordedDepartureCryTest`. |
| CRY-06 — last opponent, distinct entrance and departure cries | The opponent’s native badge identifies the species during its localized entrance cry and confirms it again after entry. Its team shows one remaining ball. The player roster excludes a mirror. A later, separately localized cry matches the same species. | Record one opponent faint at the second cry’s source onset. A live sliver measured before the cry describes earlier health. The faint supplies neither a damage timestamp nor an attack owner. | An overlapping sound, a replacement, verified surviving HP after the cry, or a contradictory result leaves the terminal decision unresolved. Moondrop archive `75672efc` and `RecordedDepartureCryTest` cover the Vaporeon exchange. |
| CRY-06 — participant-only battle cry comparisons | Start with up to three selected player species and up to three independently identified opponents. A trusted side-specific sighting can fill an unknown player slot. | Compare cries only against eligible team members. A mirror species uses one species reference pool and still requires side evidence. | Unknown slots stay empty. A cry candidate cannot add itself to the roster. An empty pool skips comparison and the captured audio retains its own evidence record. |
| CRY-06 — completed Replay, last opponent and an HP identity check | The native one-ball panel, sided entry, active badge and distinct departure cry establish the same final opponent across an HP-only identity check. | Keep that opponent visible through the finishing exchange. A recipient border pulse followed by a complete, settled living bar on the same appearance describes an earlier nonlethal hit. | A separate departure or conflicting identity keeps the handoff unresolved. A later independently supported attack still competes for credit. In the 7:30 replay, Golbat’s second Shadow Ball lands at Vaporeon’s departure cry; its first stays nonlethal. |
| CRY-06 — last Fast Move, either side in completed Replay | The last active recipient cries after an acoustically identified opposing Fast Move within its duration. A reliable complete bar shows only damage color or empty HP, or two comparable earlier hits establish sufficient damage for a mixed-color sliver. | A localized departure burst, the correct outcome label, two consecutive dark transition crops, or the adjudicated outcome can confirm the ending. Start the audio search at the cry and look backward on the source clock. Cite the attack, recipient, cry and confirmation separately. | A live column still represents surviving HP at that frame. Unknown pixels cannot prove an empty bar. A later surviving bar, living return, competing attack, shield or contradictory result can defeat attribution. A capture of the trainer’s hand alone does not identify a retrieval gesture. |
| CRY-06 — live last-opponent repeat cry | The listener independently identifies two separate cries of the established last opponent. A sided entry announcement or native badge corroborates entrance, subsequent badges establish the active species, one native ball remains, and the player roster excludes a mirror. | Record one faint at the second cry onset. Use the listener’s waveform acceptance and competing-sound checks. | A later living bar or replacement blocks the inference. The separate orange-impact path retains its own 0.90 threshold. In the November 24 17:08 archive the 0.828 repeat qualifies and the later named attack evidence credits only Golbat’s finishing Shadow Ball. |
| CRY-06 — live final cry and archive handoff | A confirmed last-active faint cites its localized departure cry. Saved playback audio and the established participants’ move references can support a lookback. | Run the bounded lookback on the match’s source clock. Before saving, let this review finish or reach its five-second wait limit, then drain its submitted evidence and any resulting credit. Stopping capture leaves already-saved audio eligible. | An earlier repeat-cry comparison does not settle the confirmed-faint lookback. An ambiguous sound or an unfinished review can leave the cause open. The saved 3:12 recording tests both overlapping clips with a stop during review. |
| CRY-06 — team changes before GO | For the last opponent’s cry, identify the player’s team from the latest complete pre-GO selection. All three configured slots share the selection’s capture time. A later confirmed team scan takes precedence. | Cite the active selection when excluding a mirror and retain all superseded entries in the ledger. | Keep slots from different selections separate. A more recent partial reading that puts the same species on the player’s team leaves the cry’s side unresolved. The 9:58 Moondrop archive `4a7895cf` exercises two complete selections. |
| CRY-06 · named charge before the last departure cry, completed Replay | The last active recipient has an independently resolved departure cry. A uniquely owned, completed charge is followed by a centered whole bar with visible live HP and an orange damage trail, then the cry within 2.5 seconds of the announcement. | Use the cry as the estimated projectile landing and faint time. Retain the announcement, bar and cry at their own source times. | A later surviving bar, a block, an appearance change or a competing attack can withhold credit. The mixed-color bar supplies no measured zero-HP time. If the impact reader misses the exchange, a recent damaged ordinary bar and a verified match to the saved departure audio can support the same inferred landing. November 23, 8:37 Moondrop, Golbat versus Vaporeon. |
| CRY-06 — charge audio in the live HUD | A preserved charged-effect recording follows a one-ball opponent badge. A complete participating species' cry matches in that recording at correlation ≥ 0.90 and passes the competing-species check. A full fit from 0.85 to below 0.90 also qualifies if another team species was compared and every other species scores at least 0.20 lower in that window. | Supply the original audio reference and localized onset to the usual cry and faint checks. Repeated slices and continuous capture of the same occurrence count once. | The charge clip by itself establishes neither a faint nor its cause. |
| TIMING-06 — repeated charge announcement before a terminal cry | A completed player charge has a native banner near the independently confirmed cry. A second, clean native read within one second confirms the same nickname and equipped move. The nickname is established by the native player badge across the same preparation. | Credit that particular charge when the clean read arrives. Keep the original cue, both banner captures, and the cry onset. | A shield, competing hit, changed participant, or surviving recipient after the proposed impact blocks credit. The 10:08 Moondrop fixture `cf51a2cd` includes a nonlethal first use of the same move. |
| COUNT — final opponent handoff without a send-in banner | A native two-to-one count decrease and a fresh exact badge for a different opponent within three seconds agree with ordinary living HP on the new appearance. | Resolve the outgoing appearance once when supporting evidence arrives. HP observed during the handoff can belong to the incoming opponent. | A switch at unchanged count establishes no loss. A conflicting intervening identity keeps the attribution open. |
| CRY-06 — badge during the entrance cry | A final opponent’s native badge is visible during its entrance cry. A subsequent ordinary healthy bar confirms it settled into battle before a distinct later cry. | Use the later cry’s onset for the faint when the existing one-ball, side and appearance checks pass. | A living return or later surviving HP still challenges the decision. |
| TIMING-06 — evidence from the same charged move | An energy entry from the announcement interpreter directly cites the named attack and agrees on its side, owner, move and source instant. | Count these as one occurrence when checking for competing finishing attacks. | An independent energy expenditure remains a competing attack. |
| TIMING-06 — repeated damaged move name from a known performer | Two distinct native announcement frames in one performance, the second captured by the terminal cry, have the same performer and each identifies the same single move on that active Pokémon’s saved card. The performer is established by species, card nickname, or an earlier sided named announcement with the same nickname in an uninterrupted appearance. | Keep the opening frame as the move source. The separate last-opponent cry bounds the inferred landing and faint. A distinctive initial in the move field or the shape of a damaged word can distinguish equipped slots. | A repeated OCR pass on one frame supplies no independent confirmation. A shared initial or word cannot select between both slots. Shielding, conflicting owners or attacks, and subsequent survival still challenge credit. The 12:12 Moondrop match has a nonlethal first Shadow Ball and a separately supported finishing Shadow Ball. |
| TIMING-06 — clipped first banner before a terminal cry | The first native banner drops the last letter of a doubled ending, as in “Shadow Bal!”. A different frame before the cry spells the uniquely equipped move in full, and the repeats agree on the performer. | An older matching badge can still support ownership when the announcement interpreter cites that complete frame for the same player, move and energy expenditure. Count one charge and retain both frames and the cry. | A conflicting performer or an unconfirmed clipped prefix leaves this path unresolved. The November 27 11:41 match has two separate Shadow Balls and one terminal cry. |
| TIMING-06c — nickname during a charge | Two native announcements agree on the complete equipped move and differ by one decorative nickname character. The opening announcement and localized entrance cry identify the uniquely configured, uninterrupted lead. An exact badge within the owner window can corroborate it. | The repeat can identify that charge even when the player-name reader was asleep and Get Ready was missed. Add credit to the existing faint when the repeat arrives. | A competing owner, switch or faint, shield, or supported survival after the landing still blocks this link. The 9:09 November 26 match has a nonlethal first Shadow Ball. |
| CRY-06 · overlapping announcement and terminal cry in Replay | A uniquely owned completed charge was already in progress, the confirmed last recipient cries, and the first saved announcement may still be visible just after cry onset. | Preserve the banner capture time. In the absence of a measured reception, the cry bounds the estimated landing and ends combat playback. Show the result at its own observed time. Inferring the first visible frame of text requires coverage of the preceding frames. |
| CRY-06 — trainer proposal, November 15 | A correctly identified non-mirror cry belongs to the opponent's independently established last remaining active Pokémon, and its source-timed HP is below full. | Test treating the cry as sufficient faint evidence for that active appearance, without requiring a zero HP outline or a second cry. If it is an entrance with full HP, test classifying it as entry. | A previously damaged Pokémon can return to the field below full HP, including as the final survivor after a teammate faints. Require the active appearance and whether an entrance is in progress to be independently resolved; stale HP, missed entry cues, uncertain cry identification, HP animation, shields/charged moves, and incomplete resource counts can all make purpose ambiguous. Full HP alone does not prove entry. The trainer-confirmed Vaporeon ending is a positive case, not universal validation or a runtime rule change. |
| CRY-06 — final active appearance, November 18 recording | A trusted one-ball badge establishes the last teammate. The Pokémon is already fighting in that appearance, and its own distinct cry accompanies departure after a received hit. | Count the departure as a faint. A bench switch is impossible. Keep the attack identity and KO credit as separate decisions. | Verify side and appearance. Its entrance cry, a mirror-species cry of uncertain origin, or the latest cry in an interrupted recording can still be ambiguous. In Moondrop match `78813508`, Vaporeon was active before the hit, cried at GO +80.718 s, then disappeared on video. This is a confirmed review example. |
| CRY-06 — final team loss | The independently identified last active Pokémon gives its distinct departure cry. | The cry accounts for the team's third loss even though the last badge ball never visibly disappears. Keep the cry onset and record one faint for the appearance. | Preserve the last measured ball count. A finishing attack needs its own evidence. |
| CRY-06 — last player after a missed ball-count update | A prior count-confirmed loss and a native two-ball read establish one remaining teammate. The departing active Pokémon's sliver changes from live HP to damage color, then its cry and a recipient-local burst accompany departure. A distinct teammate's entry banner, badge and entrance cry confirm the replacement. | In completed Replay, record one faint for the departing Pokémon and establish the replacement as the last teammate. If that damaged replacement gives a separate, localized cry before the loss, record its faint at the cry. A uniquely sided move comparison corroborated by aligned portions of the source audio can earn high-confidence KO credit. | A living return, verified HP after departure, a mirror cry, a contrary count or a competing attack bars the corresponding conclusion. Preserve the native count and the original clocks. Use the cry as an estimated landing when the damage frame is unavailable. Moondrop archive `cc1d31e2` covers Tyrunt's Dragon Tail and Pangoro's survival after Dragon Claw. |
| Finishing banner — full name followed by a clipped repeat | An independent native announcement crop corroborates a full, uniquely owned move name from the same charged exchange, with the last doubled “l” read as one. | Use the full banner's occurrence and source time for credit if the recipient's confirmed faint, shield, survival and competing-attack checks agree. | A repeat from another performer or another charge cannot corroborate the opening. Moondrop 10:31 supplies the positive case and an earlier nonlethal use of the same move. |
| CRY-06 — announced charged finish, Moondrop match `650b264c` | Replay identifies a complete cry from the already active, last opponent after a uniquely owned named charge. The recipient's flash contracts and clears on consecutive source samples in that charge phase, followed by a win. | Use the cry onset for the faint marker. Associate the charged move after checking attacker, recipient, shielding, competing attacks and subsequent living HP. The landing time is inferred. | A result, isolated flash, entrance cry or missing frame alone leaves the finish unresolved. Electrode supplies a count-confirmed comparison in this same archive. |
| CRY-06 — corroborated full cry in completed Replay | The already-active last opponent has a damaged, complete HP bar before a named charged hit. A full cry and two nonoverlapping portions of the same cry in a different original recording agree on its onset. | The two recordings support one departure and one cry-timed faint. The charge may receive credit after checking ownership, shields, later survival, and competing hits. | The landing is inferred. A living switch, a later living bar or another plausible attack withholds credit. A pre-charge Fast Move with its own nonlethal damage tick can be ruled out when the same recipient is still alive after charge preparation. Moondrop archive `2329d744` provides the Cradily case. |
| CRY-06 — retained charged banner during a repeat cry | The last active recipient has an independently measured damaged bar. A complete centered damage-colored bar, an exact named charged-impact banner and a side-resolved repeat cry agree on the exchange. | Completed Replay may credit that occurrence and use the cry onset for faint timing even when the archive lacks Match End. The HP response may precede the readable banner. Preserve both clocks. | Check the original pair of distinct cry occurrences, one-ball count, both appearances, and alternatives. A shield, later living HP, or a competing attack withholds credit. The faint does not add a match result. Recorded Rocket case `e4ce20ad` is Hydreigon’s Brutal Swing against Froslass. |
| CRY-06 — distinct repeat cry in completed Replay, Moondrop match `408e9802` | A whole cry distinctly matches the already active last opponent after an exact, uniquely owned charge announcement. An earlier independent clip identifies the same species near entry, the opponent has a verified damaged whole HP bar before the charge, and their shield count is zero. | The named charge can receive credit with inferred landing at the cry if a win follows and ownership, competing attacks, later survival and interruption checks agree. | A duplicated detection of the terminal cry, a living replacement, a later positive bar or a result by itself supplies no finishing attribution. Lanturn in `593b8a2d` is a surviving-HP control. |
| CRY-06 — overlapping full-cry detections in completed Replay | Whole-waveform fits for the same species and reference overlap on the source clock, with onset estimates within 10 ms of the earliest fit. | Count one occurrence and retain every contributing source. Use the earliest matched onset for timing. | Duplicate captures supply no additional cries. A separate entrance, another species or waveform, or a later distinct cry stays separate. KO credit still requires an eligible attack and independent departure support. Recorded case `457f590b` has two Dragon Pulses against the same opponent. |
| Cry marker in completed Replay | Both active species are identified at the cry onset and only one matches the sound. | Display the cry on that Pokémon’s side. A corroborating fragment can support an already resolved departure. | A mirror or missing identity leaves the side open. A known side alone does not establish a faint or credit an attack. |
| CRY-06 — player badge unavailable at the finish | The selected lead enters under the announcement nickname and remains active. Its recognized entrance cry or a separate player QTE and named move corroborates that identity. The finishing banner matches that nickname and identifies one configured move owner. | Credit the finishing occurrence once when the opponent faint and impact checks agree. Keep the opening evidence and earlier move as ownership references. | A player switch, faint, conflicting identity, ambiguous move owner, or competing impact leaves the link unresolved. |
| CRY-06 — incoming charged finish against the player | A native badge identifies the active recipient. Separate source clips match its entrance and terminal cry. A recent red HP reading, zero shields, a uniquely owned named charge, a flash in the player impact phase, disappearance of the flash, and a loss agree. | Completed Replay may credit that charge once, with an inferred landing at the first captured portion of the final cry. Preserve the source times for the badge, charge, cries and departure images. | The flash alone also occurs during recalls. A competing attack, living switch, later surviving HP or surrender leaves credit unresolved. Pixel archive `d2895133` has a shielded first Aerial Ace and a finishing second one. |
| CRY-06 — partial cry during a recipient flash in completed Replay | A uniquely owned charge has a named announcement against the established last opponent. A distinctive partial cry from that opponent overlaps the recipient’s independently tracked flash as it contracts and clears in the charge phase. | Credit the charge once. Replay places the inferred landing at the first flash frame and bounds the faint by the clearing frame. Keep the cry fragment, flash, announcement and badge on their original clocks. | An extrapolated cry onset is not a captured damage tick. A tied sound, living switch, later confirmed surviving HP, shield, competing hit or missing collapse withholds this association. Recorded Moondrop case `af45f682` is Gourgeist’s Seed Bomb against Vaporeon. |
| Cry reference selection — completed Replay | A species is identified in battle from an appearance, an archived battlefield crop, a faint or an attack. | Include its cry as a competing sound, even after it leaves the field. | A place on a saved team alone does not show that the Pokémon participated. Reference selection has no effect on the archived audio. |

### Listening across the result

When a result is accepted, reserve up to eight seconds of Pokémon GO audio
before its source time and 1.5 seconds after it within the same observation.
Keep the original result clock. Check the available audio against participants
only, including calls spanning the boundary. A quieter simultaneous call must
also fit the full reference and have independent signal after accounting for
the louder call. Preserve the measured scores and onsets, merge overlapping
reports of the same call, and keep entrance sounds separate. A clipped onset
alone cannot certify a complete cry. A call alone in this recording step
assigns no side, faint or KO credit.

### Naming an already-credited opponent Fast Move from repeated audio (completed review)

If an independently confirmed final player faint already has a sided FAST KO credit
but its move name is unknown, two distinct HP-border-supported opponent uses on the
same appearance can corroborate a repeated candidate from two nonoverlapping,
hash-verified audio clips. Require a complete appearance-scoped move reference pool
matching the recorded search and current catalogue, exclude the player's configured
move, use the existing coherent mixed-waveform fragments, and check both source-time
spacing and mechanical duration. A competing candidate, charge, appearance change,
missing clip/pulse, shared move or contradictory known identity leaves the name
unresolved. Preserve both source measurements and append a named revision of the
same existing credit; neither the hit clock nor the cry/faint clock changes.
This is a completed-match inferred move name, not a new witnessed attack or an
exact live energy award. Dec 21 07:50, Lopunny / Corviknight, is the initial
recorded test; the screen recording and two separately retained clips support Low
Kick. Do not derive a move name from legality or cadence alone.

### A retained announcement and a separate last-opponent cry

For live HUD credit, a completed charge announcement captured within half a second of a confirmed last opponent's departure cry can name the finisher after the faint is recorded. The announcing nickname must match a recent native player badge and the move text must uniquely identify one equipped move on the selected team. Require an injured recipient on the same appearance. Conflicting charges, a competing hit, a shield, or evidence of survival leave credit unresolved. Attach credit to the existing faint and retain the banner capture, cry onset, and publication times separately.

If a banner contains a complete charged-move name followed by `!`, the announcement ends there. Keep the full OCR reading and source crop. For a single exact banner up to 3.5 seconds before the independently confirmed final cry, an earlier crop-backed use of a different equipped move can corroborate the nickname when each move uniquely identifies the same team member and a recent native badge confirms the nickname. One missing punctuation stroke in the nickname is tolerable. Credit belongs to the current banner. A conflicting badge, verified surviving HP after reception, a block or a competing attack leaves this association unresolved.


When a departure cry independently resolves a faint, search backward on the capture clock for the last opposing attack. A uniquely sided Fast Move sound needs a known duration and an onset within twice that duration. A named charged move needs a compatible unblocked exchange. A later supported attack, a living return, or surviving HP after reception can rule out the earlier candidate. Late recognition can add or withdraw credit on the existing faint. The cry bounds an inferred landing when the impact frame is missing.

A clipped double letter in a finishing banner such as “Shadow Bal!” can match one equipped move when an earlier, different, fully named move identifies the same performer, both player charge preparations are witnessed, and the appearance is continuous.

If the first announcement crop precedes the last opponent's departure cry, a second matching crop captured up to half a second after that cry can complete the same reading. Keep the first crop as the move source. A reliable living sliver between the announcement and reception describes earlier health. A living sliver after a complete terminal impact, or after the cry when reception is inferred, contradicts credit. A late banner can update the existing faint once. In the November 25 10:10 match this distinguishes Golbat's finishing Shadow Ball from its earlier Poison Fang. An earlier crop-backed, independently announced use may corroborate the performer's nickname even if its closing exclamation mark is missing. Its entire move name and the finishing move must each have the same unique owner on the selected team. The finishing announcement and all impact, cry, badge and conflict checks still apply. In the 10:10 arrival-order test, Poison Fang establishes ownership and only Shadow Ball receives credit. A clipped name or extra trailing letter on the earlier use still requires independent corroboration.

For damage plausibility, compare the recipient's supported pre-hit HP with the attack actually performed. In recording reviews, a count of distinct QTE pops from that charge can support its strength. Missing pops leave the total uncertain. A charge's bubble inventory, haptic pulses, and a grade are different observations. None establishes the recipient's departure by itself.

If a retained banner names the attacker and uniquely identifies its equipped move, two separate archived audio clips can date that charge. Both clips must match different portions of the move sound and agree on its onset. The image's file time guides the search only.

If the last opponent already had a localized entrance cry, a later clip that continuously matches at least one second and two thirds of the same cry can support departure. Replay checks the active appearances, the last-ball badge, a centered damage profile during the charge, and the subsequent result. A missing bottom rail or a surviving HP column prevents this route from assigning credit. Competing hits, shields, and living switches still block it. A cry clipped at the beginning supplies a time bound.

Trainer wording: “hearing vaporeon cry when its hp is not 100% should be enough
for a faint by itself. a cry and full hp bar would be an entrance.” Here “by
itself” is understood in the stated context: Vaporeon is uniquely identified,
opponent-owned, and the independently confirmed last surviving Pokémon. The
[November 15 match](../verification/2026-11-15-vaporeon-shield-incinerate.md)
visually shows Vaporeon's departure and a win after the shielded charge, while
the stored sound match was not accepted by the existing reader. Compare the
proposal with previously damaged re-entries, low-HP charged sequences that
continue, active same-species mirrors, HP/read delays, and sound reference
competitors before enabling automatic faint attribution.

**Successive-cry refinement:** The trainer identifies two successive opponent
Vaporeon cries in this match: its entrance and its later faint, with no other
opponent cry between them. When both are independently identified and the
same appearance remains active, this sequence adds context beyond a single
low-HP cry: a damaged re-entry can explain the first cry but does not by itself
explain a separate subsequent cry. Keep the two source intervals distinct and
check for missed cries, overlapping clips of the same sound, re-entry, and other
cry-producing events before treating the second as an automatic faint. This is
a trainer-labelled positive case; current archived recognition has not yet
accepted both cries and the sequence has not been validated as a universal rule.

The existing production RMS-envelope matcher was not validated by this pilot;
the experiment compared actual waveforms against a small roster-specific
reference pool. Cry species, cry purpose, side and finishing-move identity
remain distinct conclusions. Same-species entry/faint matches used the same
reference waveform in these recordings; purpose came from sequence/context.

### Completed Replay audio screening — implemented, December 21

In the broad saved-audio search, a 0.80 fragment match can trigger whole-cry
verification for a 0.6–2 second cry only if the same onset is within five
seconds after the final charged move and within the last twenty seconds of
the review, including the endpoints. Consider every possible onset from the
earliest reference-tail alignment to the latest recording offset. If none
qualifies, keep the 0.95 standalone cry check. If any sound can qualify,
score every original rival for the winner and runner-up, including cries
that could not independently qualify. Screening alone establishes neither
absence of a cry nor its purpose. See [ReplayRetainedAudioRecovery](../../app/src/main/java/com/example/overdex/battle/replay/ReplayRetainedAudioRecovery.kt)
and its [boundary and competition checks](../../app/src/test/java/com/example/overdex/battle/replay/ReplayRetainedAudioRecoveryTest.kt).

### Context-dependent cry sample requirements — proposed November 12

**Partial-cry review — November 14; diagnostic, not a live acceptance rule.** If
a retained audio window begins partway through a cry, failure to match the entire
reference does not establish absence of that cry. In the reviewed ending,
Dragonair's retained 600 ms tail correlates at 0.973 while the complete-reference
comparison fails. Preserve partial coverage, reference offsets and competitors;
do not label it a complete observed cry or infer faint purpose from it alone.
Two separated windows matching different portions of one Seed Bomb likewise
support one effect, not two attacks. See the
[ending audio study](../verification/2026-11-14-ending-seed-bomb-audio.md).

**Retrospective implementation — November 14.** Replay now recovers distinct
portions of one charged effect and a separately bounded cry tail from verified
original audio. Both legal Fast and Charged references, configured/recorded extras
and cry competitors participate. A matching Fast effect remains available as a
competing cause even when no animation was scheduled. Missing references for
an active Pokémon prevent terminal attribution. Multiple windows of one effect
remain one attack.

For a missing final opponent faint, the implemented rule additionally requires
stable non-mirror identities, a unique legal performer, last-survivor count,
zero shields and native WIN. Pending/unknown competing attacks, later survival,
new charge/entry/session boundaries or missing relevant evidence leave the link
unresolved. The result is explicitly a retrospective audio reconstruction; it
neither rewrites original evidence nor creates a measured zero HP/count. The
cry's estimated onset and its original capture clock remain separate. Live cry
acceptance and universal numeric sample requirements are unchanged. See the
[implementation and regression scope](../verification/2026-11-14-ending-seed-bomb-audio.md#implemented-retrospective-recovery).

Trainer refinement: “mirror matches need to double the required samples”, then
“if user A has the same lead pokemon that user B uses as a safe swap, maybe only
3 or even 2 would be a prerequisite”. The refined proposal replaces a blanket
team-level mirror multiplier with an evidence requirement based on unresolved
side attribution.

| Rule | If… | Permitted conclusion | Limit / validation status |
| --- | --- | --- | --- |
| CRY-04 — proposed | Both sides could have produced a same-species cry in the relevant capture-time interval. | Require additional independent observations and evidence that distinguishes the sides before accepting side or KO attribution; retain the cry with unresolved attribution meanwhile. | Doubling samples is a candidate policy, not a validated threshold. Repeated or overlapping windows of the same cry are one occurrence, not independent samples. More samples alone do not identify the side or prove a faint. |
| CRY-05 — proposed | Established entry, departure or survival history rules out one side as the source, even though both teams contain that species. | Reduce the additional evidence requirement according to the remaining ambiguity. A lead on one team and later safe swap on the other need not incur the same requirement as simultaneous mirrors. | Two or three independent observations may suffice, but no numeric minimum is validated. Non-overlapping appearances must be established from source-time evidence, not assumed from roster membership or recognition completion order. Cry purpose and finishing-move attribution still require their own support. |

**Entry candidate filtering.** For a species-entry cry, use source-time faint history separately for each trainer. A confirmed faint excludes only that trainer's copy. An ordinary switch, an unsupported count, or a configured but unconfirmed roster cannot establish a faint or rule out the other team's copy. A complete witnessed or user-confirmed roster can establish absence. Keep the original acoustic rankings and existing similarity and distinct-species margin requirements. When both trainers remain possible, leave the side unresolved, including at the opening. This does not establish cry purpose or KO credit.

Acceptance examples to test: simultaneous same-species leads; a departed lead
followed by the opponent's same-species safe swap; delayed/reordered evidence;
and overlapping audio windows that must not inflate the sample count. Compare
two- and three-observation combinations with the doubled-sample hypothesis,
including ordinary switches as negative cases. This entry documents intent;
it does not change runtime thresholds.


### Repeat-cry implementation evidence (November 12)

The live shared-PCM candidate path is implemented; device validation is pending.
See [implementation and verification](../verification/2026-11-12-repeat-cry-departure-implementation.md).
The continuous 1605 recording yields four candidates and neither ordinary switch,
including reconstruction with archived species capture times and their delivery delays.
A first badge reading bounds when identity became known; it is not the exact entrance
instant. A preceding cry can belong to that appearance only within the uncertainty
interval after the last old-species sighting. Keep both original timestamps and their
references. An old-species sighting after the cry excludes that proposed appearance.
A cry-derived candidate requests independent counts; it still does not assert a faint.

Two distinct opening cries can overlap in duration. Their distinct localized onsets
must not be discarded simply because the sounds overlap. Competing same-onset species
matches remain unresolved. Correlation 0.5, margin 0.1 and 100 ms onset proximity are
pilot acoustic parameters, not universal game rules or faint confidence thresholds.

### Camera-transition pulse qualification — November 14

**FM-CAMERA-01 — implemented in completed Replay; recorded-case scope.** If a
source-timed border pulse coincides with a coherent diagonal excursion of a
complete HP bar, continuing movement and return, stable HP within measurement
jitter, and an independent nearby charged-move announcement within unchanged
appearances, its border comparison is not sufficient proof of a new Fast Move.
Retain the raw pulse and its archived derived use, and retain the qualification's
evidence references. Remove only that border basis from Replay's attack evidence.
Independent HP damage or matched recipient sight-and-sound support remains usable.

A missing bar, zero orange, unchanged HP, one moving frame, or a crop label alone
is insufficient. A changed HP plateau, incompatible/conflicting geometry, missing
return/charge corroboration, faint, switch or capture boundary prevents this
qualification. Do not suppress a whole time interval or round tiny surviving HP
to zero. One-column jitter tolerance does not disprove a subpixel hit. Validated
on the paired Nov 13 recording and synthetic controls; not a universal game rule
or a live-witness change. See
[the recorded comparison](../verification/2026-11-14-camera-transition-pulse.md).

**HP-12 — Replay HP certainty (November 14, 2026).** If a numeric HP value
has explicitly weak or invalid measurement confidence, preserve the Article
but do not use its amount as a fresh HP measurement. Missing confidence is
unknown for survival attribution. For terminal survival and the current Replay
bar, require classified live fill, complete in-frame geometry, confidence at
least 0.80, the current appearance, and no contradictory complete-bar color
profile. A tiny classified live sliver remains positive; there is no minimum
surviving percentage. The confidence score qualifies measurement support, not
the probability of an exact HP fraction.

Replay retains its historical amount internally, but shows unknown when its
latest source measurement is older than 500 ms, a later supported incoming hit
has no new HP measurement, or newer color evidence is damage-only/unresolved.
The 500 ms bound is a conservative presentation policy, not a KO window or a
validated universal game constant. Capture time governs freshness; delayed
publication cannot refresh it. A new appearance cannot inherit that certainty.

Legacy high-confidence numeric measurements without color metadata can still
corroborate team-loss ownership at their own capture time; they do not establish
current terminal survival. Low-confidence or missing-confidence measurements
cannot perform that corroboration. Independent move, pulse and faint testimony
remains available. Unknown HP neither creates zero HP nor proves a faint, move
use, or killer assignment. Original archives remain unchanged.

### Fast Move credit after a charged exchange

If a late QTE vibration cites the preparation for a charge that already completed, Replay keeps it in that charge. A new preparation can open the next charge.

If complete, aligned views of the same opponent HP bar change from a verified red sliver to orange damage, Replay can place a separately supported Fast Move at that change. Two disjoint portions of a move sound must agree on its source time. One clip can contain portions of two distinct attacks.

A matching departure cry and a count-confirmed replacement, or a last-opponent count followed by a win, can support the faint independently. A living return or even one verified surviving HP column after the proposed reception vetoes that finish. A competing attack leaves credit open. Earlier red HP supplies the lower time bound and the first matched cry fragment can bound the departure. An uncertain bar interior never establishes an observed zero.

If the opponent’s bar moved between readings, a retained full battlefield frame can show the later damage during the same appearance. The reader requires both rails and both caps, a coherent orange trail, and a localized flash below the bar. Possible live color in even one column leaves the finish unresolved. A previously verified one-ball count must still apply to that appearance, and distinct saved clips must agree on its departure cry. A strong waveform match can corroborate the original spectral read of the same clip when the estimated onsets align. The appearance and competing-attack checks still determine who gets credit.

Implemented in completed Replay and checked against the November 18 Pixel Sealeo and Vaporeon finishes and the living-switch controls.

### Live HUD during a charged move

Once the party screen departs or VS is recognized, hide setup and nickname prompts through the result. An accepted start can arm the display while the opponent badge is missing. The native opponent badge anchors the live HUD. Keep the calibrated HUD box stationary when move rows appear or disappear, clear of the announcement and QTE grade. A badge captured before the current opponent was identified cannot switch the HUD back to an earlier move list. Show a Fast Move row when the opponent has one confirmed move or only one candidate left. When several are unresolved, give the display space to the Charged Move list.

When a result is accepted, open the post-match menu once. Returning to the battle lobby retires result observation and keeps Next Match and Stop Session available. A delayed battle HUD or party reading cannot reopen combat. A trainer who hides the result menu can reopen it.

A charged-move cue can establish that combat is already underway if observation began late. That cue dates the charge. The actual GO can be earlier and remains unknown without opening evidence. A docked HUD keeps the move list in the same clear screen area through this charge, including when the inferred Match Start and the charge cue share a capture timestamp.

Use the same safe HUD anchor during a drag, on release and on reopening. If the
roster fits but the list does not, keep complete rows that exploit the active
player’s weaknesses first. A confirmed Fast Move can stay if room remains.
Without a known weakness, prefer neutral choices over resisted alternatives.
This display filter never edits move knowledge.

For announcements, prioritize aligned bright lettering by the median contrast
of its letters against nearby game pixels. Ignore the masked HUD. A clear
frame may go straight to an available reader. During a busy turn, keep a
materially clearer repeat at its own source time and a bounded retry for an
incomplete “used” line. A later blank cannot evict the readable candidate.
A high score only prioritizes a read. It cannot identify the attack.

Once Custody accepts a saved announcement crop, the announcement reader can
select it at its original capture time while the Timeline publishes earlier
records. The published text keeps links to the crop and the full OCR output.
If the filtered OCR block contains one complete named “used …!” line, the
reader can pass that line to the move resolver. Wrapped or competing move
lines retain the existing interpretation path. Species, side, and legal move
checks still determine whether the named attack can be published.

Join the center of the default HUD to the calibrated badge’s lower edge, with matching horizontal bounds. Keep the roster below the curved joint. On the 1080 × 2400 Moondrop, the November 29 pointer-location screenshots put the badge at X 645–1060 and Y 142–265. The center join is at Y 265. The HUD's move area ends before the first overlapping protected crop, so announcements and QTE grades can be read while it stays visible. The Battle HUD Draggy Box draws the shared curved HUD contour; its Y measures the upper ears, not the center seam. A native count crop that extends a few pixels below the badge can move the automatic joint only enough to clear that crop; a larger conflict falls back to clear placement.

**December 23 layout trial:** On a cramped dock, the trainer may use a
separate upper opponent-roster strip, measured between the status bar and
native badge and clear of type icons, decision timer and pointer crop.
Keep two physically separate windows; never exclude the native badge with
their combined rectangular footprint. The lower dock retains the curved
ears and ball/faint status, then places Fast Moves on the left and Charged
Moves on the right at readable text size. Show as many whole rows as fit,
including neutral and resisted alternatives; if the upper strip cannot
safely fit or Android relocates it, retain the previous roster layout.
Do not place a vertical extension inside the announcement or QTE crop.
The split presentation is experimental; it needs live validation on the XL
and does not change battle testimony or saved crop calibration.

**December 30 HUD layout:** The native Poké Ball counter already supplies the visual count. Remove only the redundant HUD count label, not its witness, Timeline record, faint inference or evidence. Keep the roster at the badge (the separate upper strip only when verified clear), use Fast Moves on the left and a wider Charged Move column on the right. Fit whole rows before optional status; if protected geometry truly cannot fit a row, indicate the space constraint when possible instead of implying the legal move pool is empty. Do not expand across protected crops or change saved calibration. Physical verification remains required.

**MOVE-02b · Hidden Power type:** If several eligible Hidden Power variants survive the same-appearance evidence, display one row with a `+` type-uncertainty marker. Keep each typed mechanical definition, eligibility and evidence in the candidate pool. If reliable, side- and phase-aligned effectiveness evidence against known defenders leaves one compatible variant, show that variant's type icon. A shared move name or shared audio reference cannot establish a type. No recognized effectiveness text is not neutral testimony: a future neutral constraint would require proven readable, unobscured coverage of the expected text across a separately witnessed hit. Treat that absence-based rule as a proposal until validated; it is not implemented by the HUD change.

When a known opponent switches out, its estimated energy stops accumulating. Its bench sprite can show estimated readiness if that balance covers a witnessed Charged Move cost, or the lowest legal cost when the moves remain unknown. A confirmed faint removes the indicator. This display creates no Timeline observation.

### Completed Replay · opponent entrance during an identity gap

When a later sided announcement or badge confirms a different opponent, a matching entrance cry close to the start of the gap can establish that appearance from the first measured cry fragment. Require a distinct preceding cry from the outgoing opponent and exclude species shared with the player. Two distinct matching Fast Move sounds can name the incoming opponent's independently supported uses when that move is exclusive to its side. Overlapping recordings of one sound count once. The handoff alone assigns neither a faint nor a damage tick. The November 22 Pixel Gallade → Jumpluff exchange is the recorded regression.

**REPLACEMENT-VIS-01 · source-reviewed faint and send-in.** If an independent archived faint and one-ball decrease identify the outgoing opponent, the incoming appearance is confirmed, and a calibrated recording brackets the exchange, render the count change, departure, complete old HP outline, empty field, Poké Ball flight, and arrival at their visible source times. Keep the new HP bar and send-in light on separate clocks. Orange damage color before the first verified empty outline supplies no zero-HP reading. Keep both original appearances, the resolved faint, and attack credit on their existing Timeline clocks. A living switch, conflicting identities or counts, or an unverified recording cannot use this presentation rule.

**REPLACEMENT-VIS-02 · return to ordinary framing.** If consecutive source images establish that the incoming body is fully grown while still centered, render growth and the subsequent camera pullback on separate clocks. Follow complete HP outlines and independently located foreground edges as the camera moves. The player can be out of shot while its HP and a supported attack are visible. Suppress a reconstructed opponent-selection dial for the matched replacement only where the recording shows its absence. Preserve witnessed timers and the underlying replacement pause for scheduling. Return to the chosen arena's ordinary slots without extending the pause or shortening an attack. Treat camera and bar placement as visual estimates wherever effects obscure the outlines.

If the selected player's card has a confirmed nickname, an exact reading of that nickname in the proper party slot or native player badge identifies the card's species. Compare nicknames with whitespace and case ignored, retaining symbols. A complete charge announcement naming that nickname and one of its equipped moves can identify the player as its owner. Cite the selected card and announcement at capture time. A card supplies identity and moveset only. A faint and finishing credit still require their own evidence. Before GO, a trainer may confirm a new nickname from a party-slot crop and bind it to a specific owned card.

### Completed Replay · shared Fast Move at a handoff

If a team loses a ball across a handoff and the incoming Pokémon is later identified with surviving HP, use that survival to narrow the earlier loss. A complete ordinary bar and a matching numeric reading from the same capture can establish survival. A Water Gun sound compatible with either Pokémon cannot settle ownership during the handoff.

For the last opponent, a one-ball badge, verified surviving HP before a completed charge, a centered complete orange-only impact, and a distinct departure cry can link the faint to that occurrence. A shield, a subsequent surviving sliver, or a plausible competing hit withholds that credit. Preserve the move, impact, and cry at their own source times.

When a complete saved selection identifies a unique lead, the player-name reader can wait up to eight seconds from battle start for a localized entrance cry and an independently identified, different opponent. Together they put the name reader to sleep through ordinary attacks and charged moves. A confirmed native nickname tied to the selected card can also finish the assignment. A player handoff, faint, forced replacement, or contradictory appearance evidence wakes a fresh check. An unresolved opening or mirror keeps the badge available. This rule schedules a reader and supplies no new identity or KO testimony.

A known charge direction wakes the defending shield strip. An unsided impact can wake both shield strips. A count reader stops collecting once its independently timed pair confirms the assignment. A nearby opponent ball strip may be checked during a ball-count assignment or briefly after a charged impact. A confirmed one-ball reading from the incoming opponent’s own native badge can identify the last opponent while its entrance cry is still playing. The later departure cry remains a separate occurrence.

### Corroborating an unreadable send-in and a clipped finishing announcement

If an incomplete opponent send-in resembles the name in a subsequent native badge, a localized cry of that species near the **send-in frame** can confirm the entrance. Require a different previous opponent and a complete player team that excludes the incoming species. Keep the send-in, badge, and cry as distinct observations and use the send-in's capture time for the appearance. A ball-count decrease can then resolve the preceding loss. A living switch can produce the same entrance evidence.

If two separate announcement frames at the last opponent's departure cry show the same clipped move and performer, check the selected card, a recent native player badge, and a different, fully named charge by the same performer during that appearance. Only the current occurrence can receive credit. The original faint, confirmed shield, competing attack, and post-impact survival checks still apply.

In the November 26 11:19 arrival-order check, “Go, Vaeron!” resolves to Vaporeon. The first Shadow Ball leaves a surviving sliver. Withholding the independent second image of the finishing banner leaves both named faints intact and the finishing move uncredited. See `RecordedCorroboratedSendInTest` and `CorroboratedOpponentEntryTest`.

### Fast Move effects during a replacement

**FM-HANDOFF-STUTTER-01 — user-stated recognition rule; silent recording and testimony regression.**
When rapid recipient effects repeat after an independently established departure and
before the next appearance, retain them as visual testimony, not as separate
landed hits or energy gains. Cadence can rule out excess counts; it cannot
prove a hit. A separately supported reception on the replacement remains
eligible, even close to the effects. An unseen target or one missing HP sample
does not by itself establish a vacancy. Preserve source times and do not apply
a blanket post-switch blackout.

The December 1 Onn Blanche recording shows the Falinks effects across the
Sealeo → Vaporeon gap. The silent recording does not establish acoustic
behavior or tap causation. `OnnFalinksHandoffRegressionTest` exercises live fusion
and Replay from timecoded testimony with independent HP controls; it does not
validate crop acquisition or the combined sight-and-sound behavior on that clip.

### Last opponent handoff with a delayed native badge

**LOSS-HANDOFF-01 — implemented; Dec. 1 Moondrop archive `245a875b`.**
For an opponent count decrease from two to one, a qualified charged-impact
empty bar and a localized outgoing cry can corroborate a departure. If a
different, noncompeting cry follows the count loss, the next exact native
badge matches that cry, and a credible ordinary HP bar confirms the entrant,
side-only HP from that cry to the badge cannot prove the outgoing species
survived. Preserve those HP readings and cite the distinct count, cries,
empty bar, badges and living-bar sources. The count still bounds the faint;
this rule does not retime it to the cry, republish a species reading, or name
the finishing move. An early surviving reading, fresh intervening badge, or
competing entrance cue does not qualify for this exception.

### Apparent HP recovery at the last opponent handoff

**LOSS-HANDOFF-02 — scoped opponent identity rule; Dec. 1 Moondrop archive
`e7d493f5`.** If the count drops from two to one, an appearance cannot recover
from a qualified red charged-impact bar at 20% HP or less to a side-only
reading at least 40 percentage points higher and use that reading to veto its
own faint. To associate the higher reading with the final entrant, require a
recent exact outgoing badge, a matching localized outgoing cry after the low
bar, a different localized cry after the count falls, the entrant's matching
exact badge within three seconds of that count, and a fresh ordinary HP
measurement within 10 percentage points of the apparent jump. Only reassign
the specific bar readings between the entrance cry and the new badge that
meet those bounds. An earlier positive reading, an unexplained sliver, a
competing identity or cry, a living return, or a count other than two to one
does not qualify for this exception. Without independent evidence the jump
does not identify a faint. With this evidence, the final entrant is alive and
the outgoing member is the one the count lost. Preserve the original HP
testimony and cite the supporting sources. This does not declare an exact
impact, grant finishing-move credit, or change HP sampling or display globally.

### Source-reviewed opponent handoff with a delayed count

**LOSS-HANDOFF-03 — completed Replay, Dec. 5 Moondrop archive `e38f4bb1`.**
If the native recording shows a one-ball loss and separate matching cry,
departure and replacement, use the observed count time to resolve its owner
against the earlier exact outgoing badge, the archived count bracket and the
new entry and native badge. Preserve the original later count Article. Use
the reviewed cry for the faint marker and keep the count, visible orange
drain, empty field, incoming badge, banner, ball, HP rail and sprite on their
own clocks. The new badge may precede the new body. The preceding incoming
charge may still be correctly shielded, including when its attacker then
faints at the camera return. If the opposite appearance is identified and
the actual hit remains unresolved, show owner-only credit. A competing
identity, count, interruption, or living return leaves the ordinary evidence
path in control. This review supplies no extra attack or measured damage.

**MOVE-REVIEW-02 — completed Replay, Dec. 5 Jumpluff entry.** If separate
fragments of the equipped move's waveform agree in the original recording
and retained audio, and independently reviewed whole rails show one
surviving recipient's loss, consider the missing performance before placing
the playback rhythm. Require stable appearances, a continuous ordinary
exchange, and no competing supported attack on that side. Use the reviewed
fire, sound, first clear loss, and trail clearance on their own clocks.
Orange detached from the live fill and continuing past the outline can be
fire behind the bar. The verified loss starts when live pixels disappear
and contiguous orange takes their place. An opposite-side border pulse
stays with its own direction. This review provides no energy or faint
credit and creates no new archive Article.

**ENTRY-LIGHT-02 — completed Replay.** A source frame can first show an
already-bright upper flare. A lower bloom can start after the ball clears
and before the new body can be identified. Use the measured light centers
and phase bounds separately from the ball landing and sprite visibility.
When the recording obscures the body, a measured light diameter and partial
foreground crop can still be shown. Begin the independent body and camera
placement track at the first readable body frame rather than stretching the
earlier obscured frames into a made-up growth curve.

**MOVE-REVIEW-03 — completed Replay, second Dec. 5 Incinerate.** A separately
named upcoming charge can leave an already-landed Fast Move's orange strip
stationary on the whole living bar through the incoming warning, shield choice,
and release. If the original recording verifies a repeated Fast Move's own
waveform, complete before-and-after rails, and the distinct incoming phase,
keep its observed receipt and the supported strip on separate clocks. A later
still-orange archive reading corroborates the hold. It supplies no clearance
time. Hide the rail at its separately witnessed concealment in the reviewed
phase. An HP recheck can be crossed only for the exact corroborated baseline
and native same-appearance badge, with an unchanged team count. Keep the
original recheck and archive samples. Visible shield selection supplies
artwork for the observed interval. Shield expenditure and finishing credit
still require their own evidence.

### Charged finishing credit without a zero-HP sample

**CREDIT-COUNT-CRY-01 — original two-to-one Replay case.** After move
publication is complete, a two-to-one opponent count drop can independently
establish the named departing Pokémon. If there is one fully named player
charge for those same appearances, a sided repeat cry within 1.5 seconds
of the announcement, and a qualified centered damage-color profile within
350 ms of that cry, the three independent signals can support finishing
credit. A profile can carry orange damage columns even when the remaining
interior is unresolved. It is corroboration, not a measured zero-HP reading.
The cry supplies the estimated landing time. Neither a later native count
nor a potentially displaced bar retimes an original Article.

Hold credit for a block, changed shields, another plausible attack,
living return, competing identity, reset, or insufficient evidence. An
unchanged shield count recovered after the replacement can corroborate the
exchange only within 12 seconds and before another completed charge. A
switch without the separate count loss is not this case. This rule does not
invent a faint, HP measurement, or reward an attack merely for being last.
The Dec. 1 Moondrop archive `c3a18fd7` covers Quagsire's Drain Punch on Sealeo.

**Replay inference principle.** If an observed later event could not have
occurred without an earlier event, show the earlier event in Replay as a
traceable inference, not as a directly measured Article. Use only the
identity, cause, and timing the evidence actually entails. A count drop proves
a faint occurred; it need not establish the exact frame, move, or recipient
without further evidence.

### Non-final knockout reconstruction across changing appearances

**KO-CHAIN-01 — implemented for verified non-final opponent losses in completed Replay.**
After the result and move publication have settled, reconcile a verified
single team-count loss with the outgoing and incoming appearances. Use
independent later identity and survival evidence to decide which appearance
owns earlier side-only readings; do not treat a replacement's positive HP
as proof the outgoing Pokémon survived. This reasoning is not specific
to a particular species, move, or a drop from two to one. If exactly one
outgoing appearance can account for the loss, name the faint. Otherwise
keep the loss and leave its owner unresolved.

Separately, credit an attack as the inferred cause only when an independently
established use, recipient-compatible impact/departure evidence, and the
resolved faint belong to the same exchange, with no credible shield,
survival, or competing attack. A late count, late badge, or late publication
may corroborate the exchange on its own source clock; none establishes an
exact damage frame. A zero-HP sample is one possible corroborator, not a
requirement. Keep each partial result rather than withholding a proven
faint or guessing its cause.

Use paired Dec. 1 Moondrop archives as distinct acceptance cases, not as
permission to loosen all timing or confidence gates: `eb4c06a4` already
names Clefable after the 3-to-2 drop but does not link Rock Tomb; `79e0b5a3`
has a 2-to-1 drop and a delayed Seviper badge, so resolve Murkrow's ownership
before considering Dragon Pulse credit. Require living switch, shielded
attack, conflicting identity, and competing attack controls. The existing
Sealeo routes remain separate controls. The shared credit route uses the
same count, recipient, charge and impact checks for both count transitions.
When the native badge lags, reassign only the credible replacement-bar
trajectory between the independently localized entry and its verified
badge. Co-timed or closely bracketed copies of the same bar do not become
separate survival evidence. Preserve competing/unexplained readings.
For player-side and final-result-only cases this is still a design rule,
not an expansion of the runtime path.

### Last-combatant departure and finishing-hit search

**KO-CHAIN-02 — initial implementation for independently verified final departures.**
Independently establish the last active combatant and reconcile its earlier
entrance (associated cry and burst where caught), side, identity and current
appearance. A later distinct cry or burst verified as that appearance's
departure supplies the faint anchor. Do not mistake a matching entrance,
shield/attack flash, repeated fragments of one cry, or a mirror-side cue for
departure. A reliable living action or HP on that same appearance after the
cue is contradictory evidence. A 1-to-0 count, numeric zero HP, shield count
reading, and match result are not required to name a verified last-combatant
faint. A result may corroborate it; a concession or result alone is not a
departure.

Once an eligible departure is established, review at match end after move
publication settles. Start with a provisional three-second lookback from the
source-time onset of the departure. Look for independently established opposing
Fast or Charged Move uses whose impact, given the move duration and battle phase,
plausibly landed in that interval on this same appearance. An announcement or
preparation timestamp is not an impact. Credit the last plausible unique hit as
inferred only if no other supported hit could account for the departure. A
witnessed block rules out that charge even if no shield count was read.
If the move name is unobserved, keep it unknown; if the cause is contested,
preserve the faint and leave the cause open. Preserve original evidence clocks
and do not fabricate an exact landing frame. Evaluate the three-second window
against recorded positive and negative examples before tightening it; include
the saved Seviper ending, an earlier nonlethal hit, a shielded attack and a
concession.

**Replay survival check for release-timed final charge credit.** A saved
match-end decision without a localized departure can carry the charge banner's
capture time. That clock is a release, not a hit. If a same-exchange centered
HP frame shows a qualified damage trail after the release, a recipient HP
sample before that damage frame does not contradict the KO. Later living HP,
a block, or an intervening exchange still prevent credit. Cite the damage
frame alongside the recorded decision, keep the original clocks, and label
the landing inferred. Without a verified cry, a localized grow, contract and
clear sequence on that last combatant can corroborate the departure when
the same exchange supplies damage, last-ball count and the matching result.
A single flash, the damage frame alone, or missing audio does not establish
a faint or measured zero HP. Recorded regression: Camerupt's Rock Tomb into Golbat,
Moondrop archive `57530f50`.

**Competing-attack check, both directions.** Between the proposed hit and the
verified departure, check source-timed Fast Move audio for a credible separate
hit before crediting a Charged Move. Before crediting a Fast Move, check for a
separate completed Charged Move in that interval. Use the audio onset and
estimated reception window rather than publication time. Qualify a competing
attack against the attacker, recipient, appearance and battle phase; don't
count duplicates, unsided/ambiguous audio, a different recipient, an
announcement without a performed move, or a confirmed block as an intervening
hit. A sufficiently supported competitor vetoes the earlier credit, but does
not automatically win credit itself. If neither can be separated from the
other, retain the faint with its cause unresolved. Verify both directions
independently. Replay limits this initial path to qualified final cries and
bursts; do not replace result-only or older historical fallbacks wholesale.
The recorded Seviper ending exercises a late badge and matched living-to-trail
transition before its repeat cry, without a zero frame. The visually verified
Swampert control exercises a confirmed last ball and burst with cries and
result withheld. Moonblast tests the captured player departure and confirms
a witnessed block can veto credit without erasing that departure.

### Provisional move associations for Trainer Correction

**KO-REVIEW-01 — Replay presentation only; first slice for a count-resolved opponent faint.**
Once a faint is established and the match evidence has settled, show
**Best guess: [move]** only when a named move has stronger positive support
than the alternatives for that same recipient appearance. A known block,
wrong side, survival contradiction, or concession cannot be promoted to a
guess. If the evidence cannot distinguish plausible options, list them in
the LCD but do not pick one. If no named move has support, leave it unknown.
Keep an existing evidence-backed association labeled as inferred when the
impact itself was not observed.

In the LCD, show source times, actual readings, competing evidence, and
what was not read; do not treat a missing shield reading as an unshielded
hit or an uncertain HP interior as measured zero. A guess does not
award KO credit, change stats or energy, or assign a hit timestamp.
Trainer Correction can supersede the displayed move as trainer-reported,
but preserves the original Overdex suggestion and its evidence. Neither
the suggestion nor the correction rewrites witnessed Articles.

The first slice reuses the positively supported charge/departure sequence in
KO-CHAIN-01 and proposes a move only when missing shield testimony prevents
credit. It does not rank terminal or Fast Move candidates. A measured block,
a shield count change, or a supported competing attack withholds the guess.
A Trainer Correction applies to the selected faint in the original Replay
and does not create a second move, KO marker, or replay attack.

### Saved Replay media index

When re-preparing a pinned recording, a previously validated directory can
locate the original media only if its checksum and decoder version are valid
and the SHA-256 of the entire open ZIP matches. File length only helps find
a candidate. An index miss calls for a fresh scan. An index hit supplies
no new testimony and authorizes no reuse of conclusions on its own. Retain
physical order, repeated entries and each reader's artifact checks.
The December 21 Pixel 12:55 draw checks both landings and both faint markers
when the app reloads the saved observations.
[Archive access](../../app/src/main/java/com/example/overdex/battle/archive/ReplayArchiveAccess.kt) ·
[Integrity checks](../../app/src/test/java/com/example/overdex/battle/archive/ReplayArchiveAccessTest.kt) ·
[Recorded opening](../../app/src/androidTest/java/com/example/overdex/battle/replay/RecordedSimultaneousReplayOpenDeviceTest.kt)

### Replay Recheck evidence

Recheck is a read-only scan for one selected faint. It reopens retained audio
and eligible frame crops around the source-clock exchange without using
prepared Replay findings as its scan result. A clip can overlap the start of the
window, but only candidates and supporting audio within the requested window
are shown. Saved particle measurements are labeled separately from pixels read
again. A named charged announcement linked to a sided shield block can rule
out that exchange as a finishing hit; a sound candidate or isolated flash
cannot award credit. Report missing media, partial coverage, and a scan with no
supported match separately. Recheck writes no Articles or Trainer Correction,
and changes neither the saved timeline nor the current Replay attribution.

**Replay shield animation from late corroboration.** A native, unsided
`BLOCKED!` callout and a one-shield decrement on the defender can identify a
block when only one named, completed charge could have spent that shield.
Include unknown attackers as competing explanations; exclude the defender's
own attacks as possible causes of its own shield expenditure. Require the
same pair without an intervening charge cue, faint, result, or capture
interruption. The animation follows the charge's reconstructed impact, not
the later callout or count clock. Do not expand the unsided-text-only window.
The December 2 Fearow match tests two blocked Brutal Swings and a third
unshielded swing.

**Paired Replay charge timing.** A clean, crop-cited partner banner with a
same-frame release can move the displayed strike earlier if exactly one
locally named charge matches it, both appearances still match, and the
alignment range fits inside the same exchange. Use the later edge of the
alignment range. Keep the local event marker, impact, shield accounting, and
source clocks. A later captured grade or a grade linked to a recorded
vibration pattern takes precedence over the paired estimate. Exclude only
conflicting grade visuals reconstructed from otherwise unlinked motion.

**Reviewed Replay handoff and Fast Move motion.** When the original footage
shows the outgoing fighter clear, the ball fly, and the next fighter
materialize, keep separate visual boundaries for those phases. The review
links an archived crop from the handoff, distinct roster slots, and matching
resolved appearances. The footage supplies the visual boundaries. A reviewed
Fast Move effect can start earlier or later than the scheduled artwork if one
archived use supports it and both active appearances stay fixed throughout
the interval. A charge, interruption, or
faint of either active appearance invalidates that fit. Keep the archived
observations and the scheduled landing, HP, energy, and credit clocks.

**Reviewed Incinerate fire.** When the recording shows the flame leave,
cover the recipient and clear at distinct times, use those times for the
fire around a uniquely supported use. A verified living send-in can
establish the visible recipient before its badge reaches the Ledger. The
fire can overlap the entrance light. Use one visual effect for the attack
and keep the later HP receipt and the original attacker and recipient evidence.

**Reviewed opponent switch.** Original footage can place the departing sprite,
incoming ball, and living replacement before the archived name read. Require
native badges with distinct identities, an unchanged surviving ball count,
and the matching archived appearance. Keep the incoming artwork separate from
the outgoing fighter’s HP, energy, and motion until their saved ownership
changes. Leave an obscured onset open.

**Reviewed send-in light.** A video can show an upper orb after the ball
clears, a halo as the incoming Pokémon appears, or a bloom at its feet that
outlasts body growth. Play only stages visible in the reviewed handoff and
use their source-frame times on that side. Keep the same boundaries on
reverse seek. Entry light does not change appearance ownership, damage,
faint credit, or the timing of another Pokémon's attack.

**Reviewed charge and faint animation.** Use separate visual bounds for
preparation, release, projectile travel, shield appearance, contact, and
the return to ordinary controls when the archived charge, defender, and
independent shield evidence establish a unique exchange. A reviewed contraction
and disappearance may animate an existing faint earlier when a retained empty
bar and same-appearance faint establish the departure. Those visual bounds
keep their own source references. Preserve recorded reception, faint credit,
and shield accounting at the existing evidence times.

**Saved charged KO visuals.** For a charge that already owns a resolved
faint, retain separate observed times for contact, the recipient’s first
whole-bar damage color, and the start of a qualified departure sequence.
Match the recipient and appearance across the charge. A localized flash
needs its own readable preceding sample and a nearby complete bar change.
Preserve a surviving column or a conflicting reading. Show only the
captured cues that qualify. A charge announcement, faint cry, late
aftermath crop, or publication time cannot fill in an unseen contact,
damage transition, or departure onset. The Replay cursor drives the
animation while the original evidence and KO decision keep their clocks.

**Replay charged-move framing.** A supported preparation and a named release
with known combatants can frame the existing attack. Keep the arena,
combatants, HP, shields, and projectiles on the same camera transform. Keep
controls and text fixed. Reuse reviewed camera cues when they agree with the
linked charge and shield. Otherwise time the estimated pan from the supported
preparation, release, and impact. If preparation was missed, a named release
with a confirmed recipient shield can open framing at release. A handoff,
competing charge, interruption,
or combat end limits the camera window. Framing preserves the recorded attack,
HP tick, and credit. Panning and zooming a flat stage approximates the native
camera's turn.

For a near combatant in an established close shot, use the front sprite until
that view clears. Keep the same stage position, HP bar, and attack endpoints.
Take reviewed facing boundaries from the visible original frames. Otherwise
use the corresponding attacker or recipient phase of the supported camera
window. Keep the ordinary rear view through unresolved phases.

**Outgoing charge reverse angle (December 14, Woodland Court).** If the
Replay model supplies a supported player charge window with preparation,
the camera turns between the combatants and frames the front of the
attacker. The recipient moves outside the frame through the QTE. Use the
reviewed pan cue or the release to start the swing toward the recipient.
When a window starts at the release, go directly from the wide shot to
impact. The pitch, combatant marks, and impact position share the same
court coordinates. A confirmed block places the shield and projectile
contact at the same point. Appearance, HP, shield use, and KO credit keep
their own evidence.
In the Golbat versus Sneasel Poison Fang clip, the turn begins around 0:02.16,
the release is visible around 0:08.92, and Sneasel is framed around 0:09.40.
These are clip offsets for this exchange. This camera applies to player
charges on Woodland Court. Incoming charges use their existing presentation.

**Centered HP ownership after a charge.** A centered impact crop can capture
the other combatant's HP before both bars return to their ordinary positions.
For a disputed opponent read after a named player charge, require two co-timed
ordinary bar pairs with the same appearances. The clean opponent outline must
corroborate a meaningfully higher reading, and the player bars must agree
with the centered fill within two columns. A confirmed opponent damage tick
or a one-column survivor keeps the original read eligible. Keep the disputed
Article in the record. When the ordinary opponent bar returns cleanly, use
that source reading for display without animating a new hit or transferring
the disputed value to the player.

**Pending Fast Move through an incoming charge in Replay.** An opposing
charge warning can close ordinary attack scheduling while one prior move is
still in flight. A source-scoped sound match entirely before the saved warning
can support that move when its canonical use cites one accepted, nonlethal
recipient tick during preparation, before release. Both appearances must stay
known and continuous. The existing sound-to-receipt tolerance applies. Keep
the receipt on its source clock and restore one playback action with its own
source links. This does not produce another damage tick, energy gain, KO claim,
or attack rhythm during the charge. The December 5 Turtonator and Cramorant
exchange tests this rule against missing audio, a clip crossing the warning,
and a missing or mistimed receipt. The source video independently places the
body lift and fire before the visible warning and the last pose after reception.

Show pending damage in orange on the existing receipt only as long as
consecutive whole-bar reads or a matching original-video review support the
same living fill and orange segment. End measured coverage at the last
readable frame. A clean contradictory bar, different appearance, or intervening
action bounds that evidence. Preserve the original reception time when the
video shows orange earlier than the saved tick.

If the pending Fast Move's attacker is then confirmed to have fainted from
the recipient's charge, the pending damage can reverse. Restore the
recipient's displayed HP from the first of two corroborating whole-bar reads
in ordinary play when they show the earlier living HP on the same appearance.
Keep the pending damage, hit, faint, and ball-count records at their source
times. A zero-ball read cannot support this check.

**Mixed HP bar in completed Replay.** If two complete, consistent bars show
living HP and adjacent pending damage on the same confirmed appearance, paint
those measured widths from the first saved profile through the last corroborated
frame. Estimate the hold between nearby captures. A small uncertainty needs a
co-timed numeric reading with matching geometry. A compatible incoming warning
can overlap that hold. A new hit, a change of appearance, conflicting HP, or an
interruption breaks the interval. This supplies display timing and keeps a
one-column survivor visible. A move, damage timestamp, and faint still require
their own evidence.

**Two named releases across a connection wait in Replay.** Use independently
retained announcements for each release. When the original recording shows a
shield choice and one confirmed spend with surviving HP, display one shield
use. Keep the camera and ordinary controls in the same phase until the
recorded view changes. A lingering shield outline can still be drawn through
the second release. Its appearance supplies no second spend or block. Use a
complete recipient bar to place the visible damage and an independently
credited faint to place the departure. Keep the release, capture, cry, and
credit clocks in the archive. The December 5 Camerupt and Jumpluff review
requires the matching original recording and both archived move occurrences.

Keep the near body, shield and HP rail in separate viewport tracks during the
reviewed camera pan. A missing locator sample leaves rail visibility open.
When the native frames show both caps and a continuous orange interior, keep
that terminal rail through the last readable frame, including during camera
motion. Use visible body bounds for framing and the first clear frame for
departure. These placements supply presentation timing and no new HP or KO
decision.

When that same recorded ending continues through a fade, blackout and result
field, the saved outcome must independently identify the result. A matched
outcome crop can check the existing video clock near the end. Use the measured
result phases on that clock and retain the accepted result timestamp and the
full recorded tail separately.

**Estimated player preparation after a confirmed block.** If the native
block of an opposing charge and the next named player release both have
retained crops, use the bounded preparation duration and repeated complete
charge-control samples to estimate when that player preparation became
visible. Keep the interval and its evidence available on the move marker.
Unavailable controls can carry over from the preceding exchange, so they
support a timing estimate only in this context. A fresh direct preparation
cue takes precedence. A visible control, identity change, confirmed Fast
Move, or capture interruption in the proposed interval invalidates the
estimate. The estimate changes playback phase timing. Get Ready, shield use,
and KO attribution retain their own evidence requirements. The November 22 Moondrop archive
and retained video samples are the control for the first Aerial Ace.

**Reviewed Replay GO clock.** Two retained, independently timed crops that
match native frames on either side of visible GO may calibrate its display
clock when a constant offset fits both samples and their uncertainties. Use
that same native-to-archive conversion for reviewed send-in, Fast Move,
charged-move, HP-trail, and faint visuals within the corroborated span. Fall
back to the visible-GO conversion for older reviews without a checked clock.
Archive elapsed times, paired offsets, and clip ranges retain their original
coordinates. The November 22 Pixel review puts its first visible GO frame
about 0.76 seconds before the saved Match Start.

When a source-aligned opening shows `3`, `2`, `1`, and `GO`, use the
reviewed visibility, fade and blank intervals for their display. Require a
retained countdown-glyph crop matched to that attempt and continuous source
footage. The two earlier glyphs may use the same translation for a bounded
opening before the first clock anchor. Seek, restart and the displayed clock
use first visible GO. The original start remains the time for the observation,
paired alignment and correction offsets. Unreviewed countdowns keep their
existing reconstruction.

When a matched crop covers the arrival but misses the lower sprite, it can
corroborate the arrival's frame time. The earlier full video frames document
the vacant field. If independent appearance evidence confirms the incoming
Pokémon shortly afterward, Replay may place its sprite at the first reviewed
frame. A brief visual lead over that confirmation carries no HP, energy, or
move credit for the incoming Pokémon.

A calibrated Fast Move animation with a cited damage receipt may span a
late count-based faint reading when the same reading already resolves to a
faint and replacement before the move. Require continuous attacker and
recipient appearances. Keep the recorded faint, receipt, and ordinary
attack-scheduling boundary at their original times.

In paired Replay, an aligned, side-reversed Fast Move with a linked recipient
damage tick and stable appearances reserves its place before Replay adds rhythm
predictions. An equivalent local HP transition on the same side takes that
place once. Separate receipts on opposite sides can overlap. A calibrated local
recording with a retained whole-bar frame can time visible fire, damage and the
orange trail independently of the peer's later recognition. Orange from the
settled hit can remain visible into the next charge until the last whole bar.
Keep both archive clocks and the source references. The reviewed visuals supply
no extra attack, energy, faint or KO credit.

If the source video shows the same recipient's last pre-hit HP and first
clearly reduced HP on either side of a supported Fast Move reception, Replay
may land that use at the first clear frame and keep the preceding frame as
the other bound. A distinct outline flash can precede or overlap that loss.
Use measured whole-bar appearance for the HP and trail where available. Leave
unclear launch timing estimated. A charge, switch or loss of observed
continuity prevents the review from matching the wrong exchange.

**Replay block attribution and Protect Shield accounting.** A supported
block, a witnessed Protect Shield graphic, and a confirmed shield spend
are separate claims with separate evidence. A supported `BLOCKED!` callout
does not by itself draw a Protect Shield or decrement a balance. A graphic
can animate without a spend. Only a verified decrease in the defending side's
shield count changes that side's balance. A count read after a switch still belongs to the team, but link the
spend to an earlier charge only when the evidence identifies that exchange
without a competing hit. A reliable drop still counts when an exception
species is active.

Check exceptions against the actual recipient at the impact time, not the
current on-screen species when Replay reads the shield count. The exception
list starts with Mimikyu's Disguise: it can block the first unshielded Charged
Attack Mimikyu takes in a battle. Require evidence of that trigger, such as
a matched block while the count remains unchanged and Disguise is still
intact, or a verified Disguised-to-Busted transition tied to the impact.
Do not reset it on a switch or infer the trigger just from the species name.
If both participants are established but neither equipped move is singled
out, show **[Defender] blocked one of [Attacker]’s Charged Attacks.** If the
move is established, name it; if the participants are not established,
do not invent them. Preserve the last observed shield count and link the
LCD evidence. No other species exception is assumed.

The Dec. 2 1:00 p.m. Moondrop match is the regression example: the impact
crop shows `BLOCKED!` after Turtonator's Brutal Swing against Mimikyu,
and the next reliable crop still shows two opponent shields. That supports
Disguise, not a third Protect Shield or a shield spend. Keep both source
times available. Also test Mimikyu with a verified shield drop and an
ambiguous block with no usable count.

**Recorded cry control for Disguise.** If Mimikyu cries near the native
“Mimikyu's disguise is busted!” callout and the same appearance continues with
living HP, keep the cry with that exchange. Count any later faint separately.
In Moondrop match `789220be`, the cry at GO+145.957 s precedes the callout
at +146.669 s and living HP at +151.681 s. A distinct cry at +152.963 s is
followed by the opponent badge changing to Dragon/Fighting and a two-to-one
ball count. This is a recorded counterexample to treating every repeat cry as
a departure. Whether breaking Disguise always plays a cry remains open.

**Proposed: rank native callouts by glyph shape.** Keep the original crop,
source clock, and raw OCR. Compare the image against the phrases legal for
that region and battle phase, including a no-match option. For named charges,
score the performer and move separately so the repeated `used` and shared
words cannot drown out the distinguishing letters. A clearly separated
best match may drive Replay provisionally. A weak or near-tied fit remains
unknown. In the LCD, report the accepted or leading phrase, runner-up, fit
and margin, visible coverage, and linked source crop. A similarity score is
not a probability. Never rewrite the native read or label a shape match as
Trainer Correction.

Callout recognition is separate from event attribution. `BLOCKED!` can
support an attack being blocked without proving that a trainer spent a
shield. A verified count change can corroborate expenditure even if sampled
after a switch; support must associate the earlier impact independently,
not assume that the later active combatant was the recipient. Crop-clipped
letters require explicit coverage accounting and competing/blank controls.

Status: offline pixel comparison only, not wired into the app. In the
December 2 1:00 p.m. archive, two withheld `Shadow Bal!` crops both rank
Shadow Ball above Seed Bomb, Shadow Sneak, and Earth Power using a separate
match's Shadow Ball reference. A held-out Seed Bomb stays Seed Bomb. The
12:58 p.m. edge-clipped `BLOCKI` did not separate from non-block text in the
first scan; do not lower a global threshold to recover it. The 1:00 p.m.
archive also contains a native Blocked callout after Brutal Swing while the
next shield crop still shows both icons. Retain that as a counterexample to
automatic shield spending.

**Replay HP steps from compressed testimony.** If a fitted fast-move cycle
contains closely spaced HP receptions, a qualified higher baseline, a
repeatable intervening level, a linked native damage tick, and a qualified
lower reading may show two separate losses. Use the reference cadence only
to fit the animation, with no change to the archived times or values. Both
appearances and the ordinary-play window must remain intact, the two losses
must be comparable, and both fitted beats must have room. Keep a bunched
drop when the intervening level is unsupported; a projected attack alone
cannot split the damage. A separately supported set of two or three hits may
divide a single aggregate loss between trustworthy endpoints in the ordinary
HP path. Neither projection awards energy or finishing-hit credit.

**One Fast Move after a charged hit.** When the camera returns after an
unshielded, nonlethal charge, compare the complete charged-impact bar with
the next complete ordinary bar for the same living recipient. Require a gap
shorter than one Fast Move, no switch or stat change, and an earlier
independently measured hit from the same attacker against that recipient.
The new live loss must be at least four columns and agree within one column
with both the earlier hit and the new pending span. A subsequent HP reading
must support the loss. Keep pending damage visible through the frame that
shows it, even when the estimated impact precedes that frame by more than
the ordinary animation duration. A reversal, competing receipt or ambiguous timing
leaves the original HP readings in place.

Two independent accepted sound matches must already establish the Fast Move
for that attacker. A single compatible comparison to that same reference
can then estimate the time of the measured loss. Apply the existing display
floor and keep the original recognition verdict. Preserve the source times,
show the step once as estimated, and grant no additional use count, energy
or KO credit. The Pixel 12:55 control is Sableye against Corviknight just
after Power Gem.

**Replay Protect Shield at impact (December 3 Moondrop fixtures).** A
recognizable perforated Protect Shield panel, scoped to one completed charged
exchange with stable participants, can animate on the recipient even if the
count is missing or late. An isolated effect of similar color is not enough.
A retained `BLOCKED!` above the charged-impact HP bar can help match a later,
one-shield decrease when no other opposing charge fits the count interval.
Without readable text, the late-count fallback requires a stable pairing
or an impact bar anchoring the earlier recipient, and no other charge cue
from that attacker or capture interruption. Keep the original count and its timestamp;
it is not the impact clock.
Mimikyu can genuinely use a Protect Shield, but Disguise's `BLOCKED!` alone
must not draw one or consume a shield. A uniquely linked native
“Mimikyu's disguise is busted!” callout distinguishes Disguise even when
the active-species read arrives later. Keep the blocked hit separate from
shield accounting and from finishing-hit credit. Trainer Corrections are
separate from recognition. The December 2 7:00, 7:09 and 7:13 p.m. Central
archives cover missed/late count reads, true shields on either side, a
similarly colored Foul Play effect, and Disguise without a Protect Shield.

### Ordinary combat presence and transition evidence (2026-12-11)

- **Separate presence from identity and verdict.** Ordinary fast-move play opens both active positions. Keep a previously established living sprite through a missing name or HP-only identity recheck while ordinary field play is still established. A missing sample is not a new contested appearance. Do not use a missing crop, camera rendering choice, or a pending check as proof of a departure. If presence is established but identity is genuinely open, keep it unknown rather than assigning an unrelated bench Pokémon. A confirmed empty-field, replacement prompt, interruption, result, or competing appearance blocks the old-sprite carry.
- **Rank identity evidence by phase.** A unique lead in the actually witnessed prebattle selection seeds the opening. After the opening, prefer exact source-timed, side-matched native badges and explicit send-in evidence for the current appearance; corroborate transitions with a source-timed participant cry. Use selected roster/bench changes and same-appearance HP as independent support, never as proof of a transition on their own. Stale badge text, unowned HP, and a plausible roster member are not authoritative identity. Do not make the strongest single reader vote for itself twice.
- **Check for a cry; do not require any one evidence channel.** Missing audio is neither agreement nor a veto. When another independent evidence chain establishes a single supported transition, label the decision **Inferred** and keep the cited observations. If several cries qualify, rank by phase, capture time, sided identity and appearance; retain competitors. A true tie, incompatible survival, shield/Disguise evidence for the proposed hit, interruption, an unresolved competing move, or unsupported side can block the corresponding conclusion. Match result, count, landed attack, and faint remain distinct decisions. A captured orange trail and WIN do not on their own prove a faint. For the bounded no-cry terminal charge path, require independently identified actors, last ball, a completed charge, an owned orange bar followed by a separately observed settled empty rail, and no supported contradiction. An empty rail bounds the faint and does not reveal the exact faint onset. Use the immediately preceding compatible opposing attack when there is no intervening damage candidate. Older archives remain unchanged.
- **Likely finisher is not KO credit.** When a source-linked named terminal charge and sustained, appearance-owned orange trail support the leading explanation but no settled empty rail or verified faint was captured, Replay may identify the likely move beside the unchanged result. Mark the faint unverified. Never add a faint time, a KO, a zero-HP measurement, or a raw event. A later attack, survivor HP, shield, confirmed switch, or interrupted ending defeats this hypothesis. The Dec. 11 Bastiodon archive is the motivating example.

### Replay continuity during identity rechecks (2026-12-03)

- If a Poké Ball decrease clears a field slot and the same side’s badge still names the confirmed fainted appearance, keep that slot empty through the repeated reading. This applies to both the live badge record and recognition of its archived image. Keep the faint, its source time and the badge available for inspection. The count can arrive after the faint pose begins. A check alone cannot establish a faint or hide a living return. Verify both sides and reverse seeks with `ReplayOrdinarySpriteContinuityTest` and the December 21 Pixel draw.
- Keep both Team Info panels present throughout Replay, including identity gaps and the ending evidence check. Counts follow their own evidence; missing values are not filled with defaults.
- For an HP-only identity recheck bracketed by the same already established, living appearance with an unchanged positive team count, Replay may hold the sprite as a presentation-only bridge. A faint in the interval, a new appearance, a count change, or an unclosed verification interval is not permission to carry the sprite forward. This does not supply HP, energy, attack ownership, or KO credit across the gap and does not modify the archive.
- Keep the established player appearance when an HP-only recheck cites a partly obscured live bar between a witnessed incoming-charge cue and its named opponent release within twelve seconds. A witnessed handoff, departure, faint, restart, or competing phase still requires its own identity decision. Settled HP and samples outside that interval still qualify for the ordinary HP recheck. Retain the original profile, recheck and timestamps. The saved shield pixels and finishing decision supply the block and KO credit separately.
- A delayed ball-count check can close without blanking the new sprite when the exact count is already assigned to the outgoing Pokémon, the cited replacement entry precedes the count, and the count-triggered badge independently confirms the same replacement without a conflicting identity. The later badge alone does not backdate an entry or award a KO. Recorded check: Carbink entered at GO+25.67 s; the GO+28.67 s count was Forretress's loss.
- Treat fast-move rhythm and HP loss as separate evidence. A pulse alone does not authorize drawing an HP drop or splitting a cluster of measurements. For example, the same archive records a player-bar drop at GO+7.574 s and a separate pulse at GO+8.724 s with the bar still at the prior post-drop level. Do not move the earlier damage to that pulse without independent evidence tying them together.

**HP-HANDOFF-02 — completed Replay, delayed badge.** A plausible HP increase
alone never assigns a species or a faint. For a bounded opponent recheck,
distinct source-linked outgoing and incoming cries (neither a player species),
a verified later exact badge linked to a settled opposing field profile, and
continuous measured opponent bars can establish the entrant from the first
corroborated ordinary field bar after the cry. Reject centered/cross-side bars,
conflicting identities or cries, connection interruptions, and unlinked later
badges. Keep the source HP and damage clocks intact; do not distribute a
cluster among attacks or attribute finishing credit. In the Dec. 5 8:03 a.m.
archive, this retires Phantump's roughly 4% bar at the first confirmed Lileep
field bar (GO+23.513), before the recorded drops at 23.773 and 24.599. The later
count still supplies its own loss evidence, not a new exact faint time.

**HP-HANDOFF-03 — return of the last player Pokémon.** When the completed
match links a native two-to-one count loss to the outgoing player's empty
bar, look between that bar and the count for a unique entrance cry. Require
a unique team member and a later exact player badge that cites both its own
native crop and the live field bar captured with the count. A mirror, missing
link, interruption or competing identity leaves the handoff open. Show the
outgoing fall at the empty bar, the return at the supported cry, and the
ball change at its own capture. Keep all three source times.

During this exchange a charged move can interrupt pending damage. Restore
the opponent's pre-charge HP at the first returning bar only when repeated
pending profiles extend back to that level and multiple returning profiles
agree with it. Require the same opponent, the linked player loss and no
competing hit. Keep a later uncredited player dip visible until independent
whole bars after the player's charge confirm the last settled level. Neither
restoration creates a hit. In the Dec. 21 Pixel draw, Surf leaves Lanturn
at about 41% on return. Annihilape and Lanturn then each perform two
recorded Fast Moves. See `RecordedSurfReturnTest`, `ReplayPlayerReturnTest`
and `ReplayPendingHpRestorationTest`.

**Completed Replay, independently reviewed recording.** A matching recording can
supply a source-timed appearance, a cropped charge name, an observed shield
block, or a departure. Keep the local review separate from the original archive
and tie it to the recorded GO and the relevant saved capture or count. An
entrance cry plus a visible exact entry and selected roster slot may backdate the
appearance without moving any measured HP. A visible block remains separate
from resource spending. Localized cry plus a visible faint and departure
effect can identify the final loss even if the last readable bar still has HP;
do not fill in a zero-HP sample or name a finishing attack without its own
evidence. Dec. 5 Moondrop review: Gourgeist's entry, both Melmetal shield
exchanges, and Melmetal's independent departure.

**Delayed one-ball review.** If the exact count is already assigned to the
outgoing opponent, that loss references the replacement's exact native badge
captured before the count, and a second exact native badge confirms the same
opponent with no intervening conflicting identity, preserve the surviving
replacement. The count still belongs to the outgoing opponent and does not
supply an extra faint or an HP reading. The Dec. 5 Marowak/Melmetal check uses
the one-ball count at GO+101.253 s.

### Live HUD and Replay regional forms from the opponent’s type icons

If two independent native opponent icon crops show the same pair of types
during one established appearance, check the pair against all forms of that
species. Use the Alolan reference only if it is the unique match by region
and the matching variants agree on their move pools. One partial reading
cannot select a form. A conflicting verified icon blocks the choice. Keep
the raw name, Pokédex number and source references. The choice applies to
that appearance’s artwork, type display and move candidates. It establishes
neither Shadow status nor a move use. Re-evaluate after a switch.

For the live HUD, wait for the opponent’s native badge and two matching
readings from different capture times. Keep the existing three-crop limit.
Once Custody accepts a native crop, the icon reader can verify its saved
pixels while earlier articles await publication. Give time-sensitive readers
first use of the frame. Two accepted readings can refine the artwork and
move list in the same HUD slot without advancing the species or HP clock.
When the Timeline catches up, use those same evidence IDs for the forecast
and charge attribution. The preview creates no testimony or energy spend.
A repeated bare badge keeps that appearance’s form.
Check a late announcement against the appearance at the banner’s capture
time, including when the type evidence arrives later. Count repeated banners
for that move once. A replacement never inherits the outgoing icon evidence.

In the December 20 Pixel recording, eight Ice/Fairy readings establish
Alolan Ninetales. Two Chilling Water banners arrive in reverse capture order
and describe one move. Corviknight’s separate Sand Attack receives the
finishing credit at the departure cry.

### Replay last-ball return without a fresh native name

When the archive's first opponent loss is already independently assigned and
a native two-to-one count is linked to a named outgoing loss, a bounded native
type change can identify the previously seen last opponent if confirmed by
earlier same-side type crops, separate cries before and after the handoff,
and an uninterrupted ending. Carry the return from that type
capture as a Replay inference, with the type crops, count, and audio references.
An unnamed bar after the handoff cannot prove the outgoing Pokémon survived.
Conflicting later species, a same-species player mirror, missing cues, or a
fresh outgoing native badge with living HP withhold this fallback. The cry
used to corroborate the returning identity need not be an entrance cry; its
original clock is preserved. This rule does not assign the last faint,
determine its HP-to-zero time, or credit a move.

**Recovered last opponent, sampled departure.** A Replay-confirmed
last-ball return can supply the side and appearance to the ending cry check
without being promoted to a native name read. Require the localized cry, a
same-side shrinking flash with two measured clear samples and a retained
crop, and the compatible result. A later living reading or return vetoes the
faint. The cry time and measured clear bound remain distinct.

For finishing credit, independently require the uniquely named unblocked
release, native zero shields, a centered opposing orange trace and matching
saved impact crop, and no supported competing attack or subsequent
survival. The partially unresolved orange reading is support, not a zero-HP
measurement. The Dec 6 Moondrop 3:46 save separates the Rock Tomb release,
orange trace, Hakamo-o's cry, and the clearing burst. Mimikyu's earlier living
Disguise cry does not meet the departure rule.

### Shield checks: cue, panel, and count (December 7)

- Accepted charge-warning text may wake a bounded crop for the defending side before its typed report reaches the Timeline. A scheduling cue is not a block or a spend. Do not wake Poké Ball readers for that cue. Coalesce its later typed duplicate, but preserve the separate impact-triggered check. Two readable, independent badge frames still confirm a count.
- On December 7's first Altaria Moonblast in the 7:39 Moondrop match, the existing impact region contains a Protect Shield pattern while the badge still reads two; the later badge reads one. The panel-shaped choice preview also matched on an earlier frame. Therefore a panel match without phase and side does not prove the player spent a shield. An unshielded Foul Play and the retained Mimikyu Disguise strips did not supply a qualifying panel in the sampled evidence. The Disguise strips do not establish full-frame detector accuracy.
- Proposed follow-up: keep a badge observation and an independently supported spend estimate separate. Do not deduct twice for one charge, overwrite the badge count, or deduct for Disguise alone. If accepted required work has not resolved by Match End, keep its source-time reservation open through a bounded search of retained evidence. A finished search with no qualifying evidence can record “not observed”; an unavailable or interrupted reader is not a completed search and must not unlock Replay. The durable reservations and spend-ledger reconciliation are not implemented by the early crop wake.

**Lower positive-choice scheduling (December 7).** The native “Attack incoming! Use a Protect Shield?” dialogue may be below the usual announcement strip. A small center-button color probe can admit an attempt to read the lower strip; neither the colors nor a partial line prove an incoming choice. A sourced, complete positive-choice read can wake the player's shield badge reader before the typed announcement. Keep the upper announcement and centered no-shields lanes unchanged. This lower cue has no other consumer, cannot prove a shield spend, and does not replace the later impact check. On saved Moondrop footage, Foul Play could match the color preflight but not the required words. The holdout covered ten actual choice episodes in two saved battles; live OCR/timing on the new build still requires a recorded positive and a let-through charge.

**Early receiving attention from the no-shields banner (December 10).** If the native center strip shows the four word shapes of “No Protect Shields remaining!” and the player has a side-owned ordinary bar at 25% HP or less from the preceding 1.5 seconds, arm the player receiving HP and terminal-particle readers on the source frame clock. Reject the shape probe if an Overdex overlay intersects its strip. The visual cue supplies scheduling only. A later independently accepted prompt can add its crop reference within that phase while the original deadline holds. The existing completion, shield, HP and faint witnesses supply their own evidence. The [recorded test strip](../../app/src/test/resources/battle/recorded-evidence/2026-11-22-receiving-prompt/README.md) covers the incoming prompt, shield choice and shielded strike, named release, and ordinary play.

### Reviewed concession: camera leaves and returns during one outgoing QTE

If a source video shows the camera hop from the player to a visibly living
last opponent and back to the player in the same active QTE, then a blackout
before release/impact and a native WIN, Replay may present **Win by concession**
as a reviewed classification. The native result is still WIN; do not invent a
finishing hit, faint, or zero-ball reading. Bind the review to the recording
hash, ordered frame times and same-match QTE, last ball, living HP and outcome.
A normal cut to the opponent after release, one black frame, a timeout or
connection-interruption report, or conflicting finish evidence must not be
promoted by this rule.

December 7 Forretress: GREAT remains active across the opponent-side view,
Gourgeist returns at EXCELLENT, and the result follows without a visible
release. Normal control in the same video: the earlier Seed Bomb stays on
Gourgeist through the QTE, then cuts to the opponent after the release. This
rule is for a reviewed recording; it does not assert that archive-only replay
or ordinary camera motion can detect the jump. A future live candidate should
trigger a bounded review of the nearby phase, native badge, impact and result
rather than wider continuous capture.

### Player switch badge reservations

An opened player switch/faint identity check, a forced-replacement prompt, or a
sided native send-in naming a different player Pokémon after GO may reserve a
player Poké Ball badge check at the cue's monotonic source time. A departure
hint can still wake capture, but it cannot make Replay wait on its own. In the
December 7 Ninetales recording, Turtonator stayed active through an early
departure hint; its three-ball pair does not fill the later Gourgeist handoff.
The reservation is not itself a switch, faint, or count. A frame-local
player departure hint may collect up to 12 small badge crops within six seconds
of the hint, including after the live count settles. Compact archives retain
scheduled player badge crops so a match result arriving first cannot discard
a later handoff's evidence. That extra capture does not confirm the hint.

A player receiving-charge cue may also wake one bounded player-ball burst
when the battlefield returns, with a timed fallback if the HP locator cannot
verify the return. This is only a capture request, not a Replay reservation or
faint. A brief hidden badge is unreadable; an unchanged pair does not end the
burst early. In the December 12 Camerupt–Altaria save, the video shows two
balls dropping to one after Dazzling Gleam before Gourgeist enters, while an
earlier living switch leaves two. The original archive missed those early
badge frames. The recording is a grading reference, not Replay evidence.

A changed player name with a cited same-frame native badge may also reserve
the check without a send-in banner. The name identifies the active Pokémon;
it does not distinguish a manual switch from replacement after a faint.
Preserve the calibrated player Poké Ball strip from acquired pixels at a
bounded cadence, independent of shared-frame delivery or OCR confirmation. A departure or a native
badge under verification may pin an interval in memory without establishing
a handoff. On archive review, only a qualified handoff may publish those
strips under its original source window. The ordinary receipt-timed reader
still measures the present count and cannot fill an earlier reservation.
The owned buffer never carries frames across a capture stream, geometry,
attempt, or match boundary.

Replay's switch-badge review runs even when a live count arrived. It walks
saved player identity evidence by source time, so a later overlay reading
cannot cancel an earlier native send-in. For each explicit or reconstructed
duty, check neighboring counts in both directions for consistency and examine
all saved eligible crops in the three seconds after the source cue, stopping
before the next handoff or lifecycle boundary. Only two independently timed
agreeing frames support a new count; if that same pair already produced a live
count, do not publish it twice. Keep the cited frames on their actual clocks.
A later pair, pre-handoff pixels, or a false departure does not supply missing
same-window evidence. Exhausted coverage with no verified pair yields
“not observed”; missing or corrupt selected media means the check could not
finish and leaves Replay locked. All findings are added only to the reviewed
view. This is the first lane of the evidence-first pass, not a claim that
other event types now have an equivalent review.

A late native count or owned bench HP reading can refresh the same completed
archive; it must not change the next match. A confirmed team loss can narrow
a faint's time but is not an exact faint frame.

### Reviewed concession: native blackout begins during an unfinished QTE

A separately reviewed recording can show QTE targets persisting over the native
blackout without a camera hop back from the defender. Match the recording clock
to the outgoing Get Ready, accepted QTE grade, known living final opponent, and
native WIN. Missing cry is not proof of concession. A witnessed release,
finishing damage/faint, timeout, or connection conflict defeats this review.
Treat the 18:46 Camerupt versus Ninetales fade as distinct from the reviewed
Forretress camera cut. Neither classification manufactures a release or KO.

### Defensive switch suggestion (HUD only)

A pressure warning uses the currently compatible opponent move types; many
exclamation marks are not proof the opponent carries or can currently throw
those moves. If a distinct player bench Pokémon is supported by the roster,
named losses, and a fresh player ball count, the HUD may highlight it only
when it lowers worst-case incoming type effectiveness without increasing
any listed threat. Missing or conflicting roster, count, identity, or play
visibility means no hint. Keep the existing energy estimate visible.

Availability here is deliberately conservative and is not an observed
switch dial. A known unchanged opening can be eligible once combat and the
bench are established. After a player appearance change, a late initial
identity, or a faint/replacement cue, require 60 seconds of observed visible
battlefield time, ignoring camera gaps, before suggesting again. This exceeds
the documented 45-second GO Battle League switch clock
([Precious Paths update](https://pokemongo.com/news/go-battle-league-precious-paths)).
Exclude positively identified non-GBL modes and conflicting mode evidence.
If the fresh count is missing, a bounded request may wake only the existing
player ball reader; it cannot turn stale or historical frames into a current
count. The colored cell belongs to Overdex’s HUD. Project bench order
from the source-timed Team Select cards; exclude the active Pokémon and
confirmed named faints. A saved team cannot establish physical order.
If only identity is supported, recommend by name without a positional
highlight. A delayed identity recheck cannot reorder the party. This does
not declare which native coordinates are tappable or cover a native evidence
crop. The visual cross-check compares both native bench sprites from one
retained frame against earlier templates from independently CP-identified
owned cards in the same match. When both references exist, the advice can
request one additional bounded pair snapshot per player appearance; it
does not submit extra CP reads. It checks both one-to-one assignments. Both
cards must be good matches and the winning pair must be clearly better.
Flat, obscured, mixed-frame, stale and weak inputs are not counterexamples.
A strong reversal flags the cards for review and leaves the HUD suggestion
by name only, without changing Team Order. One supported frame is not grounds
to revise the rule. The horizontal chooser uses its own layout and is not
sampled by the vertical bench witness.

No automatic
action, damage calculation, or Timeline testimony follows from the hint.

### PvP witness attention and badge freshness (December 9, proposed)

A cue may request closer attention without supplying the measurement it asks
for. Keep native badge name, ball count and shield count independent, scoped to
the correct side and source interval. Prefer readable badge frames around
entry, switch, faint, charge preparation and charge impact over global
high-rate polling. A later live check may refresh what the HUD shows now;
it cannot satisfy an earlier source-time Replay check. Record separate cue,
capture and publication times, and report which step was delayed or absent.
A previously confirmed zero shields can remain a trusted earlier reading;
it is not a fresh read at the result and does not itself justify more OCR.
Replay must finish any required retained-evidence search; do not invent a count
if the badge was obscured or evidence was unavailable.

Live optimization proposal: after identifying a fast move for a continuous
appearance, reduce redundant identity sampling, not independent hit, HP,
switch, or faint coverage. Use cheap evidence to reopen the heavier checks
on an appearance change, disagreement, unresolved recipient, or phase
transition. Only reduce a witness's work once before/after review shows the
same counts and observed attack timing. Use damage ticks, HP color/border
change, vertical motion, matched attack audio, effectiveness, and independently
measured energy for their respective constraints; do not count an energy
estimate derived from the candidate move as independent proof of that move.
Use cries to establish or challenge actor/lifecycle context, not to name
a move. Motion and color alone are not damage or a faint.

For charge review, keep the move name, landing, shield spend and faint as
separate conclusions. Announcements can name the move; effectiveness and
HP changes constrain impact. A shield/count change, cry, or departure burst
can corroborate the relevant outcome without naming the move. An opponent
trainer's arm extension is a scheduling candidate until independently
validated; it is not proof of a charge or a KO.

Recorded baseline: the Dec. 7 18:46 Moondrop WIN (ad0fe685) had an opponent
shield read of zero 63.822 seconds before the visible result, player shields
18.767 seconds before, and both latest ball reads 13.587 seconds before.
The save recorded Get Ready 9.309 seconds before the result and retained
no shield crop after that cue. This does not show whether a readable badge
was visible. These are source-clock ages, not decoder runtimes or proof the
values were wrong. Keep existing badge wake paths and use the recording to
verify where a timely readable crop exists, whether it was decoded and when
it published.

**Concierge, first implementation (December 9).** The existing team-resource
gate retains its timing, confirmation rules and ownership. It emits one
`BADGE_CONCIERGE` diagnostic receipt per checked Poké Ball or shield
assignment, separating cue time, wake time, first retained crop, first usable
read, decoder confirmation and native count publication. Publication carries
the Timeline wall clock and a separate monotonic receipt clock. Preparation
and impact remain separate; an older count cannot complete a newer window.
Distinguish no crop, not decoded, unreadable, no confirmation and confirmed
without publication. A receipt is a live diagnostic, not Timeline testimony
or a Replay readiness rule. Existing matches will not gain receipts
retroactively; name and attack-reader scheduling are outside this first pass.

**Concierge, returning shield badge (December 10).** A sided charge gets a
separate bounded check after its early badge read. Preparation can arm it
without waiting for a published charge; a timely sided release narrows when
it begins without cutting short the existing deadline. An early unchanged
count cannot close the later check. The ordinary two-crop counter still owns
the reading; an obscured badge supplies no count. Checks are shield-only, are
not shield-spend testimony and stop with the match or observation attempt.
Save a bounded journal of completed alarm receipts beside match diagnostics,
even with the optional profiler off. Live timing on the new build remains to
be verified; the December 9 recording (1efea3d2) supplies the three known
shield spends and an independent 2/2 → 2/1 → 1/1 → 1/0 count sequence.

**Replay ball counts and delayed identity checks (December 10).** In the 07:46
Moondrop loss (9c1a4544), the native last ball stayed lit after Camerupt's
separately supported final departure. Replay projects zero from the admitted
terminal cry and prior one-ball state, not from a zero-valued crop or LOSS
alone. In the 07:50 win (a6821c0e), a delayed 2 → 1 check cannot hide the
already announced entrant if the announcement cites an exact native badge
before the drop and a second independent exact native badge corroborates it
after, with no conflicting identity, count, or lifecycle boundary. This
keeps Tinkaton visible; it does not name the fainted Pokémon or make the win
proof of a final faint. These are playback rules, not live capture changes.

**Opponent native count and live handoff (December 10 candidate).** Once the
battle surface is established and GO is source-timed, retain a bounded history
of the calibrated native opponent Poké Ball strip from acquired frames. A lower
native reading, localized repeat departure-cry candidate, or qualified visual
departure can open the same side-scoped check. A visual flash needs the existing
particle, contraction and clearance sequence. Repeated cues share a deadline.
An unchanged pair keeps the bounded search open for the returning badge. Two
distinct, readable native frames with agreeing counts within one second can
update the live HUD. The HUD can show an aggregate loss with no named faint.
The original two crops and the accepted reading enter the Timeline with their
capture clocks and references after background preservation.

Retain the last confirmed active appearance across an incoming badge. Attribute
a count loss to the outgoing appearance only when independent evidence supports
that same handoff. Keep a living return and a delayed count tied to their actual
source times. One count slot can publish one named faint. A confirmed name can
be visible while its accepted source articles are queued. Treat a zero count,
an obscured native strip, a provisional species, or a result alone as insufficient.
The trainer-arm crop remains calibration evidence until a qualified extension
reader can distinguish the gesture from moving objects and camera changes.
The 7:50 archive reproduces the old delay. The 30-frame or one-second aggregate
gate and the five-second named-faint gate require separate live draw validation.

### Match event duration inventory (December 11, proposed attribution check)

Measure the gap between two separately named cues on the native source clock,
with a bracket for each transition. Keep clock alignment error, missing
coverage, and reader delivery latency separate. Use observed durations to
prioritize where to search. Reject an interpretation only when same-appearance
evidence and the full uncertainty bracket make its required order impossible;
a typical duration or an unobserved cue is not a veto. Apply the reviewed
mid-QTE concession rule above only with its corroborating evidence. A ball
can go dark before an HP trail settles; visible BLOCKED! can precede a sampled
move effect. Do not force those cues into an animation order.

See the [first timing inventory](../verification/2026-12-11-match-event-timing-inventory.md)
for video measurements, archive-only comparisons, and open timing questions.
This does not add a runtime threshold or grant a KO from timing alone.

### A single native count drop is a faint even without a name (December 11)

A confirmed native 3→2 or 2→1 transition during the same match establishes one
faint on that side. Make the event visible when the count is accepted; use
the outgoing active appearance at source time, not whichever name arrived
last at the publisher. A cry, true departure burst, or HP evidence can help
name the outgoing appearance; none is mandatory once the drop is confirmed.
If ownership is genuinely missing or contested, report the faint without a
name until it can be resolved. Do not faint the new arrival just because the
badge started naming it before the count reader caught up. A same-count
switch, duplicate frame, initial baseline, temporary absence, and unchanged
or unreadable badge do not qualify. The new match begins with no opponent
name carried in from the old live HUD. The count does not itself identify an
attack or give KO credit, or measure the exact native HP-to-zero instant.

The 19:57 Moondrop save supplies an opening test: three balls, exact Magikarp
badge 0.437 seconds later, then the three-to-two drop. Blastoise enters only
afterward. The short opening count-to-name gap can describe the same lead;
the old ownership rule incorrectly left that interval unassigned.

### Native crop geometry follows the badge, including unpublished frames (December 14)

The native Pixel 4 XL recording for match `c5705b58` shows two opponent balls
before Altaria's departure, then one on Clodsire's return. The Timeline stopped
at two. Its earlier published crops recovered to source rows 164–167, but the
acquired-frame monitor still used saved row 220 and could not read the badge.

When live observation confirms a native badge, let that frame supply the
monitor's crop coordinates for the same stream, attempt, and dimensions. This
does not change saved calibration, reuse any badge pixels or count, or create a
faint. Two eligible source frames must still agree on the decrease. A living
switch with an unchanged count and a hidden badge cannot submit a drop. The
shield reader's cadence and faint attribution remain separate.

**BALL-REVIEW-01 — missing slot and contradictory count (December 31, 2026).**
The Pixel 8a 14:40 and 15:22 fixtures contain raw opponent count pairs from
an x524–625 strip at 672px width; the correctly aligned x542–656 strip has
three substantial silhouettes. The shifted strip has two whole balls and a
fragment of a third. A missing/fragmentary slot is unavailable, not a spent
ball. Apply this gate on both sides and in acquired and published readers.
Keep original readings and capture times; a later greater number is a
contradiction, never resurrection. For a one-count drop, two subsequently
restored readings of the prior count plus the same uninterrupted exact native
identity and independently measured positive HP can reject the provisional
drop. A competing localized cry, charged empty bar, changed identity, lone
larger reading or missing survival proof cannot authorize that correction.
Existing independent departure and HP witnesses retain their own conclusions;
the count resolver's retraction does not disprove an independently verified
faint. Do not erase raw testimony; re-evaluate the affected count slot and
rebuild the derived timeline. These are conservative first checks, not a claim
that all witness disagreements are resolved; a future dedicated cross-witness
review should enumerate independent HP, cry, departure burst, phase, identity
and count evidence for each competing outcome. Physical acceptance pending.

**HUD placement experiment (December 31, 2026).** Once a native opponent badge
has supplied a verified bottom edge, keep the transparent HUD docked there for
the same capture source and match, including charge-camera passages when the
badge or HP bar is temporarily unavailable. HUD placement is not damage or
faint evidence. The window retains its requested body height even when HP
moves behind text; measure the original composited pixels rather than assuming
they are blank. Do not weaken HP outline/ownership checks, label obscured
evidence as observed, or allow overlay text to certify native resource rows.
Re-establish geometry for a new source or display. Manual placement and
pre/post-battle modes retain their own behavior. Physical acceptance pending.

**HP-HANDOFF-04 — opponent entry evidence reservation (December 23, 2026).**
The Dec. 21 12:55 Pixel recording showed an approximately 95.5% Lanturn
bar at GO+152.677 and GO+160.520, but the archive did not preserve the
pre-impact bar. Its opponent identity check had opened by GO+151.281.
A source-time opponent entry/charge/departure check can reserve a bounded
pair-of-bars crop when a complete settled far bar and an independent
complete lower-left player bar agree with battlefield geometry. Retain
the original crop, capture clock and check cue; reserve a late sample so
the outgoing appearance cannot use up the capture budget. A lone centered
bar, a clipped or occluded outline, or orange-only HP does not qualify.
This capture is a candidate, not species attribution, an HP change, or
attack testimony. A later consumer must establish the new appearance
before using the baseline and must not award a hit for that baseline.
The archive-only 12:55 result cannot recover a missing pre-hit measurement
by copying the reference recording or extrapolating a shrinking orange
trail. Live device acceptance and source-linked baseline consumption
remain separate work.
Compact archives must retain the bounded entry-pair crops even before an
interpretation cites them; the exact capture source and purpose grant raw
evidence retention only, never HP attribution.

### Final knockout and terminal-credit classification (December 27, 2026, proposed)

**END-CREDIT-01 — trainer direction.** On a confirmed final faint, resolve its
cause separately from the faint, survivor count, result and appearance identity.
A confirmed timeout may end the match without any final faint. Always compare
the source-time ordering of the two sides' attacks, impact, pending damage,
departure and match end. One terminal classification per independently established
faint (per side for a simultaneous KO); one independently established ending
reason per match. A missing cause must not prevent a confirmed faint.

| Classification | If… | Then… |
| --- | --- | --- |
| Fast Move KO | A supported Fast Move lands on the final combatant and causes its departure. | Credit the identified attacker and that Fast Move. |
| Charged Move KO | A supported, unblocked Charged Move lands and causes the final combatant's departure, without a separate lethal follow-up. | Credit the identified attacker and Charged Move. |
| Post-charge follow-up KO | The combatant survives the Charged Move, but has insufficient HP to survive the next supported Fast Move, or a separately supported queued Fast Move resolves as the charged exchange ends. | Credit the actually lethal Fast Move to its attacker, not the preceding charge. Preserve any pending damage and its resolution/cancellation. A red sliver or proximity to a charge alone is insufficient. |
| Secondary-effect KO | A supported secondary attack (for example, a spat-out fish/projectile) causes the final combatant's departure rather than the primary strike. | Credit the attacker and relevant attack; distinguish the secondary effect from its triggering move, retaining both where identifiable. This mechanism requires its own supporting observations; do not assume every such effect is lethal or enabled. |
| Timeout | An independently supported battle timeout determines the result before a terminal knockout is established. | Attribute the ending to **Time**, not to a Pokémon or move. Do not manufacture a faint, KO, depletion or attack. See END-08. A real faint before timeout retains its own credit. |
| Unresolved | The cause cannot yet be distinguished, or contrary evidence leaves more than one credible attack. | Preserve the known faint, optional owner-only credit and source references. Re-review surrounding evidence or accept attributed trainer review; resolve or leave unknown rather than fabricate a move. |

A confirmed concession remains a distinct non-attack ending under END-07 and
END-07a. A result animation, disconnect, blocked strike, living switch, stopped
capture, or missing badge cannot alone prove a faint or timeout. A charged
exchange is a phase, not necessarily the lethal action; distinguish a delayed
charged impact from a Fast Move that lands afterward. An identified configured
Fast Move establishes the move name for that appearance, not that it landed.
Alternative corroboration may establish a hit when an individual witness
misses it (EVIDENCE-ALT-01); disqualifying evidence must remain effective.

**Decision ownership:** the shared battle resolver shall produce the cause,
attacker/recipient appearances, relevant move or effect, confidence/status and
source references before Replay presentation. Preserve performed/impact/faint
timestamps separately (estimated times explicitly labeled). Export, statistics,
and Replay consume that same decision. Re-review appends a new attributed
decision rather than rewriting original testimony; no presentation-time
independent cause determination or double KO award.

**Acceptance, not implementation:** one positive and one contradiction control
per branch; retain living switches, shields, concessions and the December 21
12:55 simultaneous draw and both KO credits. December 27 Pixel 4 XL 18:36
archive `e2e3703f-fe7c-466d-bd6b-6294808748b9` is a held-out ordinary Fast Move
candidate: Corviknight enters at GO+143.476, configured Sand Attack identified
at +144.227, Skeledirge's bar declines from 24 live columns to 9, final
departure cry at +146.723, win at +152.114. The live record credits the owner
but the move is unknown; the paired screen recording shows the final fast
exchange. Recover the supported move without inventing a timed use or
borrowing an earlier opponent's attack. Rule and terminology are proposed;
no application code or validation claim is implied by this entry.

**Finishing-credit preparation (December 27).** The live resolver checks the
opposing history at the faint's source time. On drain, a supported name can
extend an owner-only decision for that same faint. Preserve the earlier article
and cite it from the revision. The latest valid decision describes one KO.
The name-only Fast Move inference requires an established final cry, an
identified opposing appearance and one compatible Fast Move, with corroborating
complete bar measurements during the short exchange. Pending orange alone
cannot establish a hit. On conflicting equipment, competing attacks, interrupted
capture, bad measurements or later survival, withhold this inference.
An inferred name supplies neither a performed time nor an observed impact.
An explicit timeout cue can identify a non-KO ending. A result alone cannot.

Prepare and freeze the finishing decisions before presenting frames. A renderer
can interpolate at any position without reopening the decision. An older ZIP
may have no final decision or insufficient appearance evidence. Prepare a
read-only projection for that input and keep unresolved credits visible in
the audit. This does not migrate the ZIP or certify a secondary-effect KO.

**END-QUIT-01 — native opponent-quit notification (trainer report, December 27,
2026; unverified capture).** The trainer saw text approximately “Opponent has
quit the battle” nearer the VS-screen text position than the regular
announcement position. It may have occurred with observation disabled; neither
of today's two preserved match timelines contains that wording. Do not infer
exact bounds, literal text, availability or duration from the report. Earlier
[official PvP known-issue reporting](https://niantic.helpshift.com/hc/fr/6-pokemon-go/faq/5505-new-pvp-battle-system-known-issues/?contact=1&l=id&p=web)
also identified that message during failed matchmaking, including incorrect
losses; the English help-center page now redirects to an updated issues list.
The notification alone is therefore not proof of voluntary surrender or win.

If captured after confirmed battle start, preserve the complete native crop,
exact text, source-frame clock, current phase and result as separate evidence.
Recheck a bounded VS-centered region around a departure, terminal result cue
or abrupt transition; measure it against an actual full-screen sample before
selecting the crop or adding a reader. Retain the normal announcement and
result checks. Corroborate the in-battle quit notification with cessation and
the recorded result for an opponent-quit ending; distinguish voluntary
concession from disconnect when possible. A pre-GO message, inconsistent loss,
resumed play, or capture gap remains unresolved or a matchmaking interruption,
not a fabricated concession, faint or attack credit. A controlled paired
friendly battle with one trainer surrendering after GO would provide the first
positive calibration fixture; use a pre-GO failed attempt or ordinary terminal
KO as a counterexample. No implementation or coverage claim yet.

Follow-up December 27: all four Moondrop archives were copied and hash-checked.
Three contained losses, and the fourth stopped before an accepted Match Start.
None supplied recognizable opponent-quit text. The positive fixture remains
unavailable; no placement or reliability conclusion follows.

**END-CREDIT-01 acceptance baseline (December 27):** the standalone
[`TerminalCreditScenariosTest`](../../tools/replay-acceptance/TerminalCreditScenariosTest.kt)
and [runner](../../tools/replay-acceptance/run-terminal-scenarios.sh) exercised
the previously verified production JVM distribution: 13 passed, 2 failed, 1
blocked. Named synthetic fast/charged, post-charge survival, unresolved/review,
blocked-charge, living-switch, concession and recorded simultaneous-draw
controls passed. The held-out 18:36 Pixel Sand Attack remains unnamed; a
synthetic native timeout plus recorded result has no explicit Time attribution
but does not invent a faint. Secondary-effect positive awaits source-reviewed
fixture and effect witness; the unsupported-effect control passed. No
production behavior changed by this acceptance suite. Keep these failures
visible until the shared resolver/terminal result contract addresses them.

**END-CREDIT-01 retention addendum (December 28, 2026).** In the 09:57
Pixel match, two complete opponent LIVE_COLOR reads were 14 live of 251/250
interior columns, with 23/20 orange damage columns. The screen recording
shows Vaporeon surviving Rage Fist and then departing after Annihilape's
Low Kick, while the archive contained only the first two faints and a WIN.

A valid complete live bar at or below 10% live fill, even with no orange
trail, now independently requests *raw evidence retention*. The new
provisional route keeps spaced recipient-side samples from 0.75 seconds
before to 4 seconds after the cue, with a 500 ms sampling interval except
near the cue. It ranks below the existing complete-color attention
and confirmed-faint routes, preserves the 24 MB crop cap, and requests
a source-anchored 5.5-second audio clip (1.5 seconds pre-roll, 4 seconds
post-roll), subject to genuine capture continuity and match boundaries.
The compact archive retains these source-linked clips without requiring a
recognition. Original strong color-trigger audio retains the prior duration.
A low bar, orange trail, missing beam or WIN does not prove a faint or KO;
only existing independent witnesses/resolvers decide those. Larger
retention is a scheduling/recording policy, not a change to truth thresholds.
The actual Pixel readings and bounded-memory/audio/compact-export controls
are covered by executable regressions; new live-device acceptance remains
necessary because the missing source frames cannot be retroactively captured.

**END-CREDIT-02 — compare competing endings (trainer direction, December 28,
2026).** At Match End with drained testimony, independently establish the final
appearance and evaluate the plausible terminal outcomes rather than requiring
a single departure witness. Consider direct fast hit, unblocked charge,
post-charge follow-up, secondary effect, simultaneous departure, timeout,
concession and unresolved. Rank by independent source-linked observations
that fit the timeline and explicit evidence against the competing explanation;
do not count repeated OCR of one banner or overlapping audio as independent
votes. Stronger positive evidence supersedes a weaker candidate. Missing
testimony is not contradictory testimony. A known living replacement,
settled surviving HP, shield, supported later attack, concession, interrupted
observation or incompatible result must limit or defeat the corresponding
candidate. Do not interpret a missed badge or result alone as a KO.

The winning explanation with a unique supported causal chain may be labeled
**inferred** even in the absence of a particular cry, ball drop, empty rail,
or particle witness. Preserve conflicting testimony and mark a tie or
insufficient support unresolved; do not manufacture an attack onset, a
measured landing, cry, or exact faint clock. Use a timed evidence window when
the endpoint is not witnessed. The adjudicator belongs to Match completion
and archive re-review; Replay consumes its finalized decision. A candidate
ranking is not a probability or new witness. Validate against the two
December 28 Pixel fixtures (Low Kick / Vaporeon and Hydro Pump / Solrock),
the simultaneous 12:55 draw, living switch, blocked charge, concession,
timeout and no-terminal-evidence controls. This rule is a proposed decision
contract, not a claim that implementation or live acceptance is complete.

**END-CREDIT-02 initial implementation and focused verification (December 28):**
the existing completed-match resolver now has two independently supported
routes when a timed departure is absent. A named charge, last native ball,
same-appearance pre-impact live bar and repeated full-rail depleted live
colour with consistent orange damage can support an inferred charge KO.
A one-column reading between the two depleted observations is ambiguous,
not a confirmed survival. A later positive bar or competing attack defeats
that route. The follow-up route uses a named charge, two retained live-sliver
observations and a subsequent correctly attributed Fast Move use with an
identified move and last native team ball. It selects a likely move only,
not the lethal use or its time; an unrecorded concession is still possible.
The result is the upper bound on the inferred faint, not a witnessed cry.
Match completion appends the inferred faint and its cited credit before
the publication gate drains; archive review uses the same resolver. The
presentation adapter neither awards extra energy nor creates a lethal
Fast Move for the inferred follow-up.

The saved 10:26 Hydro Pump/Solrock and 09:57 Low Kick/Vaporeon fixtures
passed archive and sealed-live-ledger adapter checks, and Replay displays
inferred credit with no observed impact time. Missing HP, blocked charge,
later survival, interruption, timeout, explicit concession, and missing
follow-up controls passed. Eight prior scorecard checks unchanged; 15
terminal acceptance checks passed, one real secondary-effect KO remains
blocked on a source-reviewed fixture. Fresh Android compilation and live
device acceptance are separate requirements; no claim of universal
coverage or exact terminal animation timing.

**END-CREDIT-02 — late final Fast Move departure (December 28, 16:03 Pixel):**
A final cry may follow the last logged nonlethal receipt just outside the
two-duration window. This invalidates naming that exact occurrence as lethal,
not the supported causal identity. When an independently identified same
appearance, repeated native damage receipts, a stable depleting positive
complete-bar series, last native ball, and qualified final departure agree,
allow an inferred move name without a performed or observed-impact clock.
Require a source-linked identity/energy handoff for unnamed attack receipts;
do not confuse stale earlier use identity with a fresh species witness.
Check phase cuts, contradictory appearance/HP, timeout, interruption and
concession before attributing. The prior match-end faint/cry may be reused
without appending another faint. At GO+125.147 the last logged Sand Attack
supports Vaporeon's six live/two orange columns, and the existing qualified
cry anchors the faint at +126.163 (1.016 s after the receipt; Sand Attack's
duration is 500 ms). The saved match and the fresh audio-reader handoff both
select Corviknight/Sand Attack/Vaporeon as inferred; no exact lethal hit
or extra attack is created. Removing native bar/energy/cry evidence, adding
a surviving bar or explicit quit leaves the credit unresolved.

**Fast Move terminal timing tolerance (trainer direction, December 28):**
The two-duration finishing candidate interval includes 25 ms of capture-time
grace at its upper boundary. For a one-turn move, 1,000 ms, 1,016 ms and
1,025 ms after the prior attack are eligible; 1,026 ms is not. An attack
with a clock after the departure is not eligible. The grace never changes
source clocks, and positive recipient HP at or after the earlier receipt
prevents the grace alone from promoting it to a specific lethal occurrence.
A separate supported terminal sound or independent corroboration may settle
the occurrence; otherwise preserve the inferred causal move. Sound-only
localization and simultaneous audio-only exact-hit attribution retain the
strict two-duration boundary; candidate rhythm tolerance is not a new audio
acceptance rule. The 16:03
Sand Attack fixture must keep its inferred credit after widening the gate,
and the older Wing Attack timing/contradiction controls must continue to pass.

**END-CREDIT-03 — alternative witness routes (trainer direction, December 29,
2026; acceptance contract).** Treat failure to obtain one reading as missing
evidence, not as a contradiction of the remaining sources. The following
routes apply to the same confirmed appearance and source-time exchange;
they must converge on one faint and at most one finishing credit.

| If | Then | Counterexample / limit |
| --- | --- | --- |
| Native team ball count decreases during a match | Resolve the departure as a faint of the outgoing active appearance even if cry or burst is missing. Retain the count timestamp. | Do not transfer the faint to the incoming appearance; invalid readings and match reset are not count decreases. |
| Distinct species-matched departure cry and correctly owned departure burst, with a count decrease | Confirm and localize the faint; rank preceding opposing attacks separately. | Overlapping sound clips are one cry; burst can be recall. Do not assume attack identity from cry. |
| HP transition is not witnessed, but distinct departure cry, actual departure burst, final result, and competing terminal explanations support the same outcome | Evaluate the KO and causal move rather than rejecting for missing native HP. Mark inferred when appropriate. | Contradictory surviving HP, living replacement, explicit quit, timeout or interrupted recording precludes this path; count/result alone supplies no named attack. |
| A settled live red sliver is followed by a spatially consistent equally sized orange prefix, a retained recipient impact, departure evidence and an independently established eligible opposing move | Consider inferred finishing credit even when unrelated background columns are uncertain or the second native reader missed the settled reading. Retain raw statuses, crop IDs, geometry and clocks. | Orange-only or uncertainty alone does not prove a faint. No global color-threshold relaxation and no fabricated hit time. |
| A named charge finishes while verified recipient live HP remains positive, and a distinct later Fast Move depletes the same appearance | Attribute the KO to that Fast Move, not the nonlethal charge. | Do not count the pending charge animation as a fast attack or infer a distinct use from cadence alone. |
| Reliable HP stays unchanged across a hypothesized damaging attack with no independent use evidence | Do not insert a damaging use or award energy solely from cadence; a real use may still be supported by independent input/audio/impact evidence. | Shield/zero damage, transient or failed HP crop, uncommitted pending damage and capture gaps do not by themselves establish no attack. |
| Cry and departure burst occur with no observed count decrease | Evaluate living switch versus faint using corroboration; preserve uncertainty if neither wins. | Missing count is not proof of an unchanged count; confirmed count loss overrides a switch candidate. |

A supported surviving reading after an earlier hit prevents *that exact
occurrence* from receiving later KO credit unless evidence identifies a
later effect. Resolve attacker, move and recipient separately; a supported
move identity need not establish exact lethal-use timing. Match finalization
and archive review share the decision; Replay only renders it. For each
route remove a witness in a copy and test an independent corroborating route
and a contradictory control. New 12:25 Pixel archive (Vaporeon; five live
columns to five orange with four uncertain, retained impact and departure),
02:15 Pixel, Sealeo post-charge, and living switch/concession/blocked-charge
controls are the initial fixtures. The pending Current Work terminal brick
is narrower than this contract; the entire matrix has not been validated
as a whole.

**HUD-ANNOUNCEMENT-01 — native text territory (trainer direction, January 1,
2027).** If a live HUD dock intersects the announcement or QTE grade crop,
retain the native badge seam but split the visible surface into a short, wide
Fast Move crossbar and an independent right-aligned Charged Move stem. Reserve
the calibrated announcement and grade band in full; the stem begins below it
and must also clear the result crop, QTE glyph territory and inactive-player
cards. A transparent window spanning that gap is not equivalent to no window:
its rectangular OCR exclusion can remove native letters. Keep each actual
window footprint separate. If there is insufficient safe space, report
overflow instead of spreading text through protected territory. This is a
presentation constraint, not battle testimony; HP occlusion and reader failure
do not prove a loss. The original 13:19 Pixel 8a archive `b50519e7` has eight
truncated move names and native full banners visible behind the old HUD. The
new geometry tests use the recorded physical size and measured native badge;
a new phone recording must verify actual text and touch clearance.

**CHARGE-06c — clipped right edge with repeated native evidence (January 1,
2027).** Resolve a partial printed move name only when the named active actor
is independently side-located before the matching trusted Get Ready/Attack
Incoming phase; the original banner supplies a source-linked typed Used cue;
and two different native announcement crops and OCR geometries independently
retain the same left prefix at the HUD mask edge. Compare that prefix with
the exhaustive mechanical definitions of the match-pinned catalogue. A
unique definition can support one inferred named spend on the original
Used clock; preserve its derivation basis and raw evidence. A competing
prefix, ambiguous side/name/form or legal move, foreign or unpinned pool,
missing native phase/crop or reused image is not permission to guess. Do
not resolve names by arbitrary edit distance or award a second spend for
the same banner. Jan 1 live-inference fixtures recover four Brutal Swings in
`b50519e7` and four uniquely supported charges in `93b0b3b1`; ambiguous Ear,
Dr and Dra, a lone ending Ro, and opponent reads without the requisite
phase stay unresolved. The fixtures re-run retained source rows; existing
archives are unchanged, and automatic completed-archive re-review is not
implemented by this brick.

**HUD-ANNOUNCEMENT-02 — actual upper clearance, January 1, 2027.** The
13:58 Pixel 8a recording shows the fallback roster and a narrow right-hand
charge list, but 12 of 13 native charge announcements acquired names and
all accepted ball counts followed 3→2→1. The device status-bar rectangle ends
at 121px, and the captured native badge starts about 162–167px. The old 16dp
sprite minimum fits the 104-row badge sample only at exactly 121px and fails
at 122px; slightly higher badge positions also fail. Allow compact measured
sprites down to 12dp, still entirely outside the actual status, badge and
type territories. The measured crossbar reserves only the actual badge
bottom clearance instead of the full decorative joint; the independent
noninteractive stem may extend to the safe display edge, with smaller
internal gutters and an overflow-safe two-column fast-move crossbar. Do not
relax the announcement, QTE, result or inactive-card crop protections.
The recorded native badge image, real 121px status height, shifted 101-row
badge control, unsafe status/type controls, and existing HUD/badge tests
pass offline; real overlay placement and legibility need a new physical
recording. No witness confidence, timing or battle inference changes.
