package com.openwbd3.core.game

import com.openwbd3.core.db.ActivityDatabase
import com.openwbd3.core.db.ButtonDef
import com.openwbd3.core.db.LevelDef
import com.openwbd3.core.dcr.BitmapInfo
import com.openwbd3.core.dcr.DcrArchive
import kotlin.math.abs
import kotlin.random.Random

enum class GameScreen {
    SPLASH,
    START,
    RULES,
    PLAYING,
    TALLY,
    GAME_OVER,
    HIGH_SCORES,
}

enum class RoundEndReason(
    val message: String,
    val portraitMemberName: String,
) {
    AMMO("You ran out of stuff to throw.", "OutOfAmmoPic"),
    TIME("Lunch break's over!  You ran out of time.", "OutOfTimePic"),
    ARREST("You were arrested for your deviant behavior.", "ArrestedPic"),
    INJURED("Surgery is expensive.  Try to be more careful.", "InjuredPic"),
}

enum class SoundId(val castName: String) {
    MISS("Splat2.AIF"),
    SKATER_HIT("kid.aif"),
    OOH("Oooh w/splat.AIF"),
    DONT_DO_THAT("Don't Do That.AIF"),
    CAR_HIT("Squish.AIF"),
    STEVE("steveSnd"),
    AWNING_HIT("Splat.AIF"),
    WHATS_GOIN_ON("What's Goin' On w/splat.AIF"),
    COP_CAR("Cop Car Hit.AIF"),
    DUDE("Dude w/splat.AIF"),
    UHH("Uhh w/splat.AIF"),
    OLD_LADY("Old Lady Hit.AIF"),
    HEY_CUT_THAT_OUT("Hey cut that out.AIF"),
    BIKE_HIT("bike2.aif"),
    CLOWN_HIT("clown.aif"),
    WINDOW_KID_HIT("WindowKid.aif"),
    LADY_STROLLER("ladycry"),
    ROGER("rogerSnd"),
    JGLENN("glenn1Snd"),
    JESUS("jesus1Snd"),
    HIT_WILLY("willie hitSnd"),
    WILLY_THANX("williethanxSnd"),
    DOGGIE("dog whineSnd"),
    PUPPY_PEE("dog pissSnd"),
    WINDOW_PILOT("boy 2 Snd"),
    AIRPLANE("planeSnd"),
    PLANE_CRASH("plane hit Snd"),
    FALL_OFF_BUILDING("fall crash Snd"),
    END_OF_LEVEL("level End Snd"),
}

data class RectI(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun isEmpty(): Boolean = right <= left || bottom <= top

    fun intersect(other: RectI): RectI {
        val l = maxOf(left, other.left)
        val t = maxOf(top, other.top)
        val r = minOf(right, other.right)
        val b = minOf(bottom, other.bottom)
        return if (r > l && b > t) RectI(l, t, r, b) else ZERO
    }

    companion object {
        val ZERO = RectI(0, 0, 0, 0)
    }
}

data class RenderSprite(
    val memberNum: Int,
    val locH: Int,
    val locV: Int,
    val transparentBg: Boolean,
    val isRichText: Boolean = false,
)

data class RenderText(
    val text: String,
    val x: Int,
    val y: Int,
    val maxWidth: Int,
    val colorRgb: Int,
    val textSizePx: Float = 11f,
    val bold: Boolean = false,
    val centered: Boolean = false,
)

data class RenderFrame(
    val screen: GameScreen,
    val stageWidth: Int,
    val stageHeight: Int,
    val sprites: List<RenderSprite>,
    val texts: List<RenderText>,
    val activeButtons: List<ButtonDef>,
    val score: Int,
    val ammo: Int,
    val timerSec: Int,
    val levelNumber: Int,
    val totalLevels: Int,
    val soundsToPlay: List<SoundId>,
)

data class HighScoreEntry(
    val name: String,
    val score: Int,
)

data class InputState(
    var left: Boolean = false,
    var right: Boolean = false,
    var shift: Boolean = false,
    var duck: Boolean = false,
    var dragTargetH: Int? = null,
)

/**
 * Clean-room faithful gameplay engine for Waterballoon Drop 3.
 * Runs at Director's original 15 FPS simulation clock (4 ticks per frame, 60 ticks/sec).
 */
class Wbd3Engine(
    val archive: DcrArchive,
    private val rng: Random = Random.Default,
) {
    val stageWidth: Int = archive.stageWidth
    val stageHeight: Int = archive.stageHeight
    val frameRate: Int = archive.frameRate.coerceAtLeast(1)

    val activityDb: ActivityDatabase = run {
        val m = archive.memberNumberByName("Main Activity DB")
            ?: error("Main Activity DB not found in archive")
        val txt = archive.texts[m] ?: error("Main Activity DB text missing")
        ActivityDatabase.parse(txt)
    }

    val levels: List<LevelDef> = activityDb.levels

    var screen: GameScreen = GameScreen.SPLASH
        private set

    // Director 60 Hz tick counter (advances by 4 ticks per 15-FPS frame).
    var ticks: Int = 0
        private set

    var totalScore: Int = 0
        private set
    var currentLevelIndex: Int = 0
        private set
    var ammo: Int = AMMO_START_COUNT
        private set
    var hitsThisRound: Int = 0
        private set
    var timerSec: Int = 60
        private set
    var roundReason: RoundEndReason? = null
        private set

    // Rules navigation (Rules0..Rules13)
    var rulesPageIndex: Int = 0
        private set
    private val rulesFrames: List<String> = (0..13).map { "Rules$it" }.filter { archive.labels.containsKey(it) }

    // High score list (managed locally offline)
    val highScores: MutableList<HighScoreEntry> = mutableListOf()

    // Bomber Man state
    private enum class BomberState { IDLE, TURNING_LEFT, LEFT, STOP_FROM_LEFT, TURNING_RIGHT, RIGHT, STOP_FROM_RIGHT, DUCKING, DYING }

    var bomberH: Int = BOMBER_START_H
        private set
    var bomberV: Int = BOMBER_START_V
        private set
    private var bomberState: BomberState = BomberState.IDLE
    private var bomberVelH: Int = 0
    private var bomberTurnCounter: Int = 0
    private var bomberRunSwitch: Boolean = false
    private var bomberMember: Int = 0
    private var bomberImpactTick: Int = 0

    // Round state
    private var roundActive: Boolean = false
    private var roundEnding: Boolean = false
    private var roundEndTick: Int = 0
    private var levelTimeLimitSec: Int = 60
    private var secondsStartTicks: Int = 0
    private var lastSpawnCheckTick: Int = 0
    private var waveCursor: Int = 0
    private var generatedJnGlenn: Boolean = false
    private var currentProjectileType: String = "EGG"

    // Projectiles (up to 10 concurrent)
    private data class Projectile(
        val type: String,
        val baseMember: Int,
        val totalFrames: Int,
        var x: Int,
        var y: Int,
        var vx: Int,
        var vy: Int,
        var altArt: Boolean = false,
        var splatting: Boolean = false,
        var splatCounter: Int = 0,
        var currentMember: Int = baseMember,
    )

    private val projectiles = Array<Projectile?>(MAX_PROJECTILES) { null }

    // Targets (up to 10 concurrent)
    private enum class TargetState { MOVING, HIT, BUST, CALLING_COPS, WILLY_WAVE, PUPPY_PEE, RISING_AWAY, EMERGING, IDLE, RETREATING }

    private data class TargetSpec(
        val stationary: Boolean,
        val locH: Int,
        val locV: Int,
        val leftBaseName: String,
        val rightBaseName: String,
        val walkOrEmerge: IntArray,
        val idleCycle: IntArray,
        val hitCycle: IntArray,
        val sound: SoundId,
        val basePoints: Int,
    )

    private data class ActiveTarget(
        val typeKey: String,
        val spec: TargetSpec,
        var difficulty: Int,
        val goingRight: Boolean,
        val leftBaseMem: Int,
        val rightBaseMem: Int,
        var x: Int,
        var y: Int,
        var currentMember: Int,
        var state: TargetState,
        var cycleCounter: Int = 0,
        var eventCounter: Int = 0,
        var idleStartTick: Int = 0,
        var willyBeenHit: Boolean = false,
        var dogPees: Boolean = false,
        var dogHasPeed: Boolean = false,
        var jesusVelocity: Double = 0.0,
        var floatingLayer: Boolean = false,
    )

    private val targets = Array<ActiveTarget?>(MAX_TARGETS) { null }

    // Airplane hazard (spawned by WINDOWPILOT)
    private enum class PlaneState { INACTIVE, FLYING, ASCENDING, DELAYING }

    private var planeState: PlaneState = PlaneState.INACTIVE
    private var planeGoingRight: Boolean = true
    private var planeX: Int = -254
    private var planeY: Int = AIRPLANE_BASE_V
    private var planeDifficulty: Int = 1
    private var planeCycle: Int = 0
    private var planeDelayStartTick: Int = 0
    private var planeMember: Int = 0

    // Foreground truck occluder
    private var truckActive: Boolean = false
    private var truckX: Int = TRUCK_START_H
    private var truckLastStartTick: Int = 0
    private var truckLastSwitchTick: Int = 0
    private var truckSwitch: Int = 0
    private var truckBaseMember: Int = 0

    // Floating score popups
    private data class ScorePopup(
        val text: String,
        val x: Int,
        var y: Int,
        val spawnTick: Int,
    )

    private val scorePopups = ArrayList<ScorePopup>()

    // Per-frame sound triggers
    private val pendingSounds = ArrayList<SoundId>()

    // Resolved member numbers cached from archive
    private val memCenterBomber = memberOrZero("Center Bomber")
    private val memBomberDuck = memberOrZero("Bomber_Duck")
    private val memBomberDie1 = memberOrZero("BomberDie1")
    private val memTomato1 = memberOrZero("Tomato1")
    private val memEgg1 = memberOrZero("Egg1")
    private val memPlaneL = memberOrZero("LBndPlane1")
    private val memPlaneR = memberOrZero("RBndPlane1")
    private val memTruck1 = memberOrZero("Truck1")
    private val memTruck2 = memberOrZero("Truck2")
    private val memOkFallback = memberOrZero("bu-ok1")

    private val targetSpecs: Map<String, TargetSpec> = buildTargetSpecs()

    init {
        bomberMember = memCenterBomber
        planeMember = memPlaneL
    }

    private fun memberOrZero(name: String): Int = archive.memberNumberByName(name) ?: 0

    fun setHighScores(entries: List<HighScoreEntry>) {
        highScores.clear()
        highScores.addAll(entries.sortedByDescending { it.score }.take(10))
    }

    fun qualifiesForHighScore(score: Int = totalScore): Boolean {
        if (score <= 0) return false
        return highScores.size < 10 || score > (highScores.lastOrNull()?.score ?: 0)
    }

    fun recordHighScore(name: String): List<HighScoreEntry> {
        val clean = name.trim().ifEmpty { "PLAYER" }.take(16)
        highScores.add(HighScoreEntry(clean, totalScore))
        val sorted = highScores.sortedByDescending { it.score }.take(10)
        highScores.clear()
        highScores.addAll(sorted)
        return highScores.toList()
    }

    fun startNewGame() {
        totalScore = 0
        currentLevelIndex = 0
        startLevel(0)
    }

    fun startLevel(levelIndex: Int) {
        if (levelIndex >= levels.size) {
            enterGameOver()
            return
        }
        currentLevelIndex = levelIndex
        val lv = levels[levelIndex]
        screen = GameScreen.PLAYING
        roundActive = true
        roundEnding = false
        roundReason = null
        ammo = AMMO_START_COUNT
        hitsThisRound = 0
        levelTimeLimitSec = lv.timeLimitSec
        timerSec = lv.timeLimitSec
        secondsStartTicks = (ticks / 60) + levelTimeLimitSec
        lastSpawnCheckTick = 0
        waveCursor = 0
        generatedJnGlenn = false
        currentProjectileType = lv.projectileType

        bomberH = BOMBER_START_H
        bomberV = BOMBER_START_V
        bomberState = BomberState.IDLE
        bomberVelH = 0
        bomberTurnCounter = 0
        bomberRunSwitch = false
        bomberMember = memCenterBomber

        projectiles.fill(null)
        targets.fill(null)
        scorePopups.clear()
        planeState = PlaneState.INACTIVE
        truckActive = false
        truckLastStartTick = ticks
    }

    fun enterGameOver() {
        screen = GameScreen.GAME_OVER
        roundActive = false
        roundEnding = false
    }

    fun openStartScreen() {
        screen = GameScreen.START
        roundActive = false
    }

    fun openRules(page: Int = 0) {
        rulesPageIndex = page.coerceIn(0, (rulesFrames.size - 1).coerceAtLeast(0))
        screen = GameScreen.RULES
    }

    fun openHighScores() {
        screen = GameScreen.HIGH_SCORES
    }

    fun pressPrimaryAction() {
        when (screen) {
            GameScreen.SPLASH -> openStartScreen()
            GameScreen.START -> startNewGame()
            GameScreen.PLAYING -> dropProjectile()
            GameScreen.TALLY -> {
                if (currentLevelIndex + 1 < levels.size) {
                    startLevel(currentLevelIndex + 1)
                } else {
                    enterGameOver()
                }
            }
            GameScreen.GAME_OVER -> openHighScores()
            GameScreen.HIGH_SCORES -> openStartScreen()
            GameScreen.RULES -> {
                if (rulesPageIndex + 1 < rulesFrames.size) {
                    rulesPageIndex++
                } else {
                    openStartScreen()
                }
            }
        }
    }

    fun handleStageTap(stageX: Int, stageY: Int): Boolean {
        val buttons = currentButtons()
        for (btn in buttons) {
            if (btn.contains(stageX, stageY)) {
                dispatchButton(btn)
                return true
            }
        }
        return false
    }

    private fun dispatchButton(btn: ButtonDef) {
        when (btn.eventCode.uppercase()) {
            "NEWGAME" -> startNewGame()
            "SWITCHACTIVITIES" -> when (btn.eventArg) {
                1 -> openStartScreen()
                100 -> openRules(0)
                80 -> openHighScores()
                else -> openStartScreen()
            }
            "MADVANCEACTIVITY" -> when (screen) {
                GameScreen.TALLY -> {
                    if (currentLevelIndex + 1 < levels.size) startLevel(currentLevelIndex + 1)
                    else enterGameOver()
                }
                GameScreen.GAME_OVER -> openHighScores()
                GameScreen.RULES -> if (rulesPageIndex + 1 < rulesFrames.size) rulesPageIndex++
                else -> Unit
            }
            "MREGRESSACTIVITY" -> {
                if (screen == GameScreen.RULES && rulesPageIndex > 0) rulesPageIndex--
            }
        }
    }

    fun dropProjectile(): Boolean {
        if (screen != GameScreen.PLAYING || !roundActive || roundEnding) return false
        val slot = projectiles.indexOfFirst { it == null }
        if (slot < 0) return false

        // Report drop to GameMgr (decrements ammo and triggers round end when ammo < 1)
        ammo--
        if (ammo < 1) {
            triggerRoundEnd(RoundEndReason.AMMO)
        }

        val isTomato = currentProjectileType == "TOMATO"
        val baseMem = if (isTomato) memTomato1 else memEgg1
        val startX = bomberH + (bomberVelH / 2)
        val startY = bomberV
        val startVx = bomberVelH / 2
        projectiles[slot] = Projectile(
            type = currentProjectileType,
            baseMember = baseMem,
            totalFrames = 7,
            x = startX,
            y = startY,
            vx = startVx,
            vy = 0,
            currentMember = baseMem,
        )
        return true
    }

    /** Advance simulation by one 15-FPS frame (= 4 Director ticks). */
    fun stepFrame(input: InputState): RenderFrame {
        pendingSounds.clear()
        ticks += TICKS_PER_FRAME

        if (screen == GameScreen.PLAYING) {
            stepPlaying(input)
        }

        return buildRenderFrame()
    }

    private fun stepPlaying(input: InputState) {
        // 1. Timer + wave spawner (mirrors Roof Game Mgr Object.mExitFrameEvent)
        val remaining = secondsStartTicks - (ticks / 60)
        if (remaining < timerSec) {
            timerSec = remaining.coerceAtLeast(0)
        } else if (ticks - lastSpawnCheckTick > SPAWN_CHECK_TICK_INTERVAL) {
            checkSpawnTarget()
        }
        if (timerSec == 0 && !roundEnding) {
            triggerRoundEnd(RoundEndReason.TIME)
        }

        // 2. Score popups drift upward 1px/frame for 60 ticks
        val popIter = scorePopups.iterator()
        while (popIter.hasNext()) {
            val pop = popIter.next()
            if (ticks - pop.spawnTick > SCORE_POPUP_DURATION_TICKS) {
                popIter.remove()
            } else {
                pop.y -= 1
            }
        }

        // 3. Bomber Man input & movement
        stepBomber(input)

        // 4. Projectiles
        for (i in projectiles.indices) {
            val proj = projectiles[i] ?: continue
            stepProjectile(i, proj)
        }

        // 5. Targets (+ airplane if WINDOWPILOT active)
        for (i in targets.indices) {
            val tgt = targets[i] ?: continue
            stepTarget(i, tgt)
        }

        // 6. Foreground truck
        stepTruck()

        // 7. End-of-round 3-second linger -> RoofTally
        if (roundEnding && (ticks - roundEndTick) > ROUND_END_LINGER_TICKS) {
            roundActive = false
            roundEnding = false
            screen = GameScreen.TALLY
            pendingSounds.add(SoundId.END_OF_LEVEL)
        }
    }

    private fun checkSpawnTarget() {
        val lv = levels[currentLevelIndex]
        val activeCount = targets.count { it != null }
        if (roundActive && !roundEnding && activeCount < lv.maxTargets && rng.nextInt(3) == 0 && lv.waves.isNotEmpty()) {
            val wave = lv.waves[waveCursor % lv.waves.size]
            waveCursor = (waveCursor + 1) % lv.waves.size
            spawnTarget(wave.targetType, wave.difficulty)
        }
        lastSpawnCheckTick = ticks
    }

    fun spawnTarget(typeName: String, difficulty: Int): Boolean {
        if (!roundActive || roundEnding) return false
        val key = typeName.uppercase()
        if (key == "JGLENN" && generatedJnGlenn) return false
        val spec = targetSpecs[key] ?: return false
        val slot = targets.indexOfFirst { it == null }
        if (slot < 0) return false

        val leftMem = memberOrZero(spec.leftBaseName)
        val rightMem = memberOrZero(spec.rightBaseName)
        if (leftMem == 0 && rightMem == 0) return false

        if (spec.stationary) {
            if (key == "WINDOWPILOT") {
                launchAirplane(difficulty)
            }
            targets[slot] = ActiveTarget(
                typeKey = key,
                spec = spec,
                difficulty = difficulty,
                goingRight = true,
                leftBaseMem = leftMem,
                rightBaseMem = rightMem,
                x = spec.locH,
                y = spec.locV,
                currentMember = leftMem,
                state = TargetState.EMERGING,
                cycleCounter = 1,
            )
        } else {
            val goingRight = rng.nextBoolean()
            val baseMem = if (goingRight) rightMem else leftMem
            val memW = archive.bitmaps[baseMem]?.width ?: 40
            val startX = if (goingRight) -memW else stageWidth + memW
            targets[slot] = ActiveTarget(
                typeKey = key,
                spec = spec,
                difficulty = difficulty,
                goingRight = goingRight,
                leftBaseMem = leftMem,
                rightBaseMem = rightMem,
                x = startX,
                y = spec.locV,
                currentMember = baseMem,
                state = TargetState.MOVING,
                cycleCounter = 1,
                dogPees = (key == "DOGGIE" && rng.nextInt(3) == 0),
            )
        }
        if (key == "JGLENN") generatedJnGlenn = true
        return true
    }

    private fun launchAirplane(difficulty: Int) {
        planeState = PlaneState.FLYING
        planeDifficulty = difficulty
        planeGoingRight = rng.nextBoolean()
        planeMember = if (planeGoingRight) memPlaneR else memPlaneL
        planeY = AIRPLANE_BASE_V
        val w = archive.bitmaps[memPlaneL]?.width ?: 45
        planeX = if (planeGoingRight) -w else stageWidth + w
        planeCycle = 0
        pendingSounds.add(SoundId.AIRPLANE)
    }

    private fun stepBomber(input: InputState) {
        if (bomberState != BomberState.DYING) {
            // Translate continuous InputState into BomberMan state transitions
            val dragX = input.dragTargetH
            val wantLeft: Boolean
            val wantRight: Boolean
            if (dragX != null && !input.duck) {
                val delta = dragX - bomberH
                wantLeft = delta < -6
                wantRight = delta > 6
            } else {
                wantLeft = input.left && !input.right
                wantRight = input.right && !input.left
            }

            when {
                input.duck -> {
                    bomberState = BomberState.DUCKING
                    bomberMember = memBomberDuck
                }
                bomberState == BomberState.DUCKING && !input.duck -> {
                    bomberState = BomberState.IDLE
                    bomberMember = memCenterBomber
                }
                wantLeft -> {
                    if (bomberState != BomberState.LEFT && bomberState != BomberState.TURNING_LEFT) {
                        bomberState = BomberState.TURNING_LEFT
                        bomberTurnCounter = 0
                    }
                }
                wantRight -> {
                    if (bomberState != BomberState.RIGHT && bomberState != BomberState.TURNING_RIGHT) {
                        bomberState = BomberState.TURNING_RIGHT
                        bomberTurnCounter = 0
                    }
                }
                else -> {
                    if (bomberState == BomberState.LEFT || bomberState == BomberState.TURNING_LEFT) {
                        bomberState = BomberState.STOP_FROM_LEFT
                        bomberTurnCounter = 0
                    } else if (bomberState == BomberState.RIGHT || bomberState == BomberState.TURNING_RIGHT) {
                        bomberState = BomberState.STOP_FROM_RIGHT
                        bomberTurnCounter = 0
                    }
                }
            }
        }

        when (bomberState) {
            BomberState.DYING -> {
                val elapsed = ticks - bomberImpactTick
                bomberMember = when {
                    elapsed in 10 until 20 -> memBomberDie1 + 1
                    elapsed >= 20 -> 0
                    else -> memBomberDie1
                }
            }
            BomberState.DUCKING -> {
                if (bomberVelH > 0) bomberVelH = maxOf(0, bomberVelH - 2)
                else if (bomberVelH < 0) bomberVelH = minOf(0, bomberVelH + 2)
            }
            BomberState.LEFT -> {
                bomberRunSwitch = !bomberRunSwitch
                bomberVelH = -BOMBER_MAX_VEL
                bomberMember = memCenterBomber - 2 - if (bomberRunSwitch) 1 else 0
            }
            BomberState.TURNING_LEFT -> {
                if (bomberTurnCounter >= TURN_SEQ_VEL.size) {
                    bomberState = BomberState.LEFT
                    bomberVelH = -BOMBER_MAX_VEL
                } else {
                    bomberVelH = -TURN_SEQ_VEL[bomberTurnCounter]
                    bomberMember = memCenterBomber - TURN_SEQ_OFF[bomberTurnCounter]
                    bomberTurnCounter++
                }
            }
            BomberState.RIGHT -> {
                bomberRunSwitch = !bomberRunSwitch
                bomberVelH = BOMBER_MAX_VEL
                bomberMember = memCenterBomber + 2 + if (bomberRunSwitch) 1 else 0
            }
            BomberState.TURNING_RIGHT -> {
                if (bomberTurnCounter >= TURN_SEQ_VEL.size) {
                    bomberState = BomberState.RIGHT
                    bomberVelH = BOMBER_MAX_VEL
                } else {
                    bomberVelH = TURN_SEQ_VEL[bomberTurnCounter]
                    bomberMember = memCenterBomber + TURN_SEQ_OFF[bomberTurnCounter]
                    bomberTurnCounter++
                }
            }
            BomberState.STOP_FROM_LEFT -> {
                if (bomberTurnCounter > 0) {
                    bomberState = BomberState.IDLE
                    bomberVelH = -BOMBER_MAX_VEL / 3
                    bomberMember = memCenterBomber
                } else {
                    bomberVelH = -BOMBER_MAX_VEL * 2 / 3
                    bomberMember = memCenterBomber - 1
                    bomberTurnCounter++
                }
            }
            BomberState.STOP_FROM_RIGHT -> {
                if (bomberTurnCounter > 0) {
                    bomberState = BomberState.IDLE
                    bomberVelH = BOMBER_MAX_VEL / 3
                    bomberMember = memCenterBomber
                } else {
                    bomberVelH = BOMBER_MAX_VEL * 2 / 3
                    bomberMember = memCenterBomber + 1
                    bomberTurnCounter++
                }
            }
            BomberState.IDLE -> {
                bomberVelH = 0
            }
        }

        val speedMult = if (input.shift) 2 else 1
        val step = bomberVelH * speedMult
        val dragX = input.dragTargetH
        bomberH = if (dragX != null && !input.duck && bomberState != BomberState.DYING && abs(dragX - bomberH) < abs(step)) {
            dragX.coerceIn(BOMBER_LEFT_H, BOMBER_RIGHT_H)
        } else {
            bomberH + step
        }

        if (bomberH < BOMBER_LEFT_H) {
            bomberH = BOMBER_LEFT_H
            if (bomberState != BomberState.DYING && bomberState != BomberState.DUCKING) {
                bomberState = BomberState.IDLE
                bomberMember = memCenterBomber
            }
            bomberVelH = 0
        } else if (bomberH > BOMBER_RIGHT_H && bomberState != BomberState.DYING) {
            bomberH = BOMBER_RIGHT_H
            bomberState = BomberState.DYING
            bomberVelH = 0
            bomberImpactTick = ticks - 10
            pendingSounds.add(SoundId.FALL_OFF_BUILDING)
            triggerRoundEnd(RoundEndReason.INJURED)
        }
    }

    private fun strikeBomberByAirplane() {
        if (bomberState == BomberState.DYING) return
        bomberState = BomberState.DYING
        bomberMember = memBomberDie1
        bomberImpactTick = ticks
        bomberVelH = 0
        pendingSounds.add(SoundId.PLANE_CRASH)
        triggerRoundEnd(RoundEndReason.INJURED)
    }

    private fun stepProjectile(slot: Int, p: Projectile) {
        if (!p.splatting) {
            if (p.y > GROUND_V) {
                startProjectileSplat(slot, p)
                pendingSounds.add(SoundId.MISS)
                return
            }
            val pRect = spriteRect(p.currentMember, p.x, p.y)
            if (checkProjectileCollision(pRect)) {
                startProjectileSplat(slot, p)
                return
            }
            if (p.vx > 0) p.vx -= 1 else if (p.vx < 0) p.vx += 1
            p.vy += 2
            p.x += p.vx
            p.y += p.vy
            p.currentMember = p.baseMember + if (p.altArt) 1 else 0
            p.altArt = !p.altArt
        } else {
            p.splatCounter++
            if (p.splatCounter > p.totalFrames) {
                projectiles[slot] = null
            } else {
                p.currentMember = p.baseMember + p.splatCounter - 1
            }
        }
    }

    private fun startProjectileSplat(slot: Int, p: Projectile) {
        p.splatting = true
        p.splatCounter = 3
        if (p.splatCounter > p.totalFrames) {
            projectiles[slot] = null
        } else {
            p.currentMember = p.baseMember + p.splatCounter - 1
        }
    }

    private fun checkProjectileCollision(projRect: RectI): Boolean {
        if (!AWNING_RECT.intersect(projRect).isEmpty()) {
            pendingSounds.add(SoundId.AWNING_HIT)
            return true
        }
        for (t in targets) {
            if (t == null) continue
            if (checkTargetImpact(t, projRect)) return true
        }
        return false
    }

    private fun checkTargetImpact(t: ActiveTarget, projRect: RectI): Boolean {
        val hittable = if (t.spec.stationary) {
            t.state == TargetState.EMERGING || t.state == TargetState.IDLE
        } else {
            t.state == TargetState.MOVING || t.state == TargetState.WILLY_WAVE || t.state == TargetState.PUPPY_PEE
        }
        if (!hittable) return false

        val tRect = spriteRect(t.currentMember, t.x, t.y)
        val hit = projRect.intersect(tRect)
        if (hit.isEmpty()) return false

        if (t.spec.stationary) {
            awardHit(t, t.spec.basePoints * t.difficulty, t.spec.sound)
            t.difficulty += 2
            t.state = TargetState.RETREATING
            t.cycleCounter = 0
            if (t.typeKey == "WINDOWPILOT" && planeState != PlaneState.INACTIVE) {
                planeState = PlaneState.ASCENDING
            }
            return true
        }

        when (t.typeKey) {
            "COP" -> {
                triggerRoundEnd(RoundEndReason.ARREST)
                t.state = TargetState.BUST
                t.cycleCounter = 0
                pendingSounds.add(t.spec.sound)
            }
            "OLDLADY" -> {
                t.state = TargetState.CALLING_COPS
                t.cycleCounter = 0
                pendingSounds.add(t.spec.sound)
            }
            "WILLYBROWNLIMO" -> {
                if (t.state == TargetState.WILLY_WAVE) {
                    val collH = hit.left + (hit.right - hit.left) / 2
                    val offset = collH - t.x
                    val hitWilly = if (t.goingRight) {
                        offset > -97 && offset < -51
                    } else {
                        offset > 51 && offset < 94
                    }
                    if (t.cycleCounter < WILLY_WAVE_CYCLE.size - 5) {
                        t.cycleCounter = WILLY_WAVE_CYCLE.size - 5
                    }
                    hitsThisRound++
                    if (hitWilly && !t.willyBeenHit) {
                        totalScore += WILLY_BONUS_POINTS
                        pendingSounds.add(SoundId.HIT_WILLY)
                        spawnPopup(WILLY_BONUS_POINTS, t.x, tRect.top - 5)
                    } else {
                        val pts = t.spec.basePoints * t.difficulty
                        totalScore += pts
                        pendingSounds.add(t.spec.sound)
                        t.difficulty += 2
                    }
                    t.willyBeenHit = true
                } else {
                    awardHit(t, t.spec.basePoints * t.difficulty, t.spec.sound)
                    t.difficulty += 2
                    t.state = TargetState.HIT
                    t.cycleCounter = 0
                }
            }
            else -> {
                awardHit(t, t.spec.basePoints * t.difficulty, t.spec.sound)
                t.difficulty += 2
                t.state = TargetState.HIT
                t.cycleCounter = 0
            }
        }
        return true
    }

    private fun awardHit(t: ActiveTarget, points: Int, sound: SoundId) {
        hitsThisRound++
        val bm = archive.bitmaps[t.currentMember]
        val rect = spriteRect(t.currentMember, t.x, t.y)
        val popX = if ((bm?.width ?: 0) > 50) t.x + 20 else rect.right
        val popY = if ((bm?.width ?: 0) > 50) rect.top - 5 else rect.top
        spawnPopup(points, popX, popY)
        totalScore += points
        pendingSounds.add(sound)
    }

    private fun spawnPopup(points: Int, x: Int, y: Int) {
        val clampedX = when {
            x < 0 -> 0
            x > stageWidth -> stageWidth - 40
            else -> x
        }
        scorePopups.add(ScorePopup(points.toString(), clampedX, y, ticks))
    }

    private fun stepTarget(slot: Int, t: ActiveTarget) {
        if (t.spec.stationary) {
            if (t.typeKey == "WINDOWPILOT") stepAirplane()
            t.cycleCounter++
            when (t.state) {
                TargetState.EMERGING -> {
                    if (t.cycleCounter > t.spec.walkOrEmerge.size) {
                        t.cycleCounter = 0
                        t.state = TargetState.IDLE
                        t.idleStartTick = ticks
                    } else {
                        t.currentMember = t.leftBaseMem + t.spec.walkOrEmerge[t.cycleCounter - 1]
                    }
                }
                TargetState.IDLE -> {
                    if (t.cycleCounter > t.spec.idleCycle.size) t.cycleCounter = 1
                    t.currentMember = t.leftBaseMem + t.spec.idleCycle[t.cycleCounter - 1]
                    val duration = (4 * 60) - (t.difficulty * 60) + (2 * 60)
                    if (t.idleStartTick + duration < ticks) {
                        t.state = TargetState.RETREATING
                        t.cycleCounter = 4
                    }
                }
                TargetState.RETREATING -> {
                    if (t.cycleCounter > t.spec.hitCycle.size) {
                        if (t.typeKey == "WINDOWPILOT") planeState = PlaneState.INACTIVE
                        targets[slot] = null
                    } else {
                        t.currentMember = t.leftBaseMem + t.spec.hitCycle[t.cycleCounter - 1]
                    }
                }
                else -> Unit
            }
            return
        }

        // Generic moving target
        if (t.typeKey == "WILLYBROWNLIMO" && t.state != TargetState.WILLY_WAVE && !t.willyBeenHit) {
            val offScreen = if (t.goingRight) (t.x > 457 || t.x < 74) else (t.x < -58 || t.x > 289)
            if (!offScreen && rng.nextInt(20) == 0) {
                t.state = TargetState.WILLY_WAVE
                t.cycleCounter = 0
            }
        }
        if (t.typeKey == "DOGGIE" && t.dogPees && !t.dogHasPeed) {
            val reachedHydrant = if (t.goingRight) t.x > PUPPY_PEE_STOP_H else t.x < PUPPY_PEE_STOP_H
            if (reachedHydrant) {
                t.state = TargetState.PUPPY_PEE
                t.dogHasPeed = true
                t.cycleCounter = 0
                pendingSounds.add(SoundId.PUPPY_PEE)
            }
        }

        // John Glenn half-speed slowdown at difficulty 1
        t.eventCounter++
        if (t.typeKey == "JGLENN" && t.difficulty == 1 && (t.eventCounter % 2) != 0) {
            return
        }

        val baseMem = if (t.goingRight) t.rightBaseMem else t.leftBaseMem
        val memW = archive.bitmaps[baseMem]?.width ?: 40

        when (t.state) {
            TargetState.PUPPY_PEE -> {
                t.cycleCounter++
                if (t.cycleCounter > PUPPY_PEE_CYCLE.size) {
                    t.state = TargetState.MOVING
                    t.cycleCounter = 0
                } else {
                    t.currentMember = baseMem + PUPPY_PEE_CYCLE[t.cycleCounter - 1]
                }
            }
            TargetState.WILLY_WAVE -> {
                t.cycleCounter++
                if (t.cycleCounter == 16) pendingSounds.add(SoundId.WILLY_THANX)
                if (t.cycleCounter > WILLY_WAVE_CYCLE.size) {
                    t.state = TargetState.MOVING
                    t.cycleCounter = 0
                } else {
                    t.currentMember = baseMem + WILLY_WAVE_CYCLE[t.cycleCounter - 1]
                }
            }
            TargetState.MOVING -> {
                t.cycleCounter++
                if (t.cycleCounter > t.spec.walkOrEmerge.size) t.cycleCounter = 1
                t.currentMember = baseMem + t.spec.walkOrEmerge[t.cycleCounter - 1]
                if (t.goingRight) {
                    t.x += t.difficulty
                    if (t.x > stageWidth + memW) targets[slot] = null
                } else {
                    t.x -= t.difficulty
                    if (t.x < -memW) targets[slot] = null
                }
            }
            TargetState.HIT -> {
                t.cycleCounter++
                if (t.cycleCounter > t.spec.hitCycle.size) {
                    when (t.typeKey) {
                        "JESUS" -> {
                            t.state = TargetState.RISING_AWAY
                            t.jesusVelocity = 0.0
                            t.floatingLayer = true
                        }
                        "JGLENN" -> t.cycleCounter = 8
                        else -> {
                            t.state = TargetState.MOVING
                            t.cycleCounter = 0
                        }
                    }
                } else {
                    t.currentMember = baseMem + t.spec.hitCycle[t.cycleCounter - 1]
                }
            }
            TargetState.BUST -> {
                t.cycleCounter++
                if (t.cycleCounter <= t.spec.hitCycle.size) {
                    t.currentMember = baseMem + t.spec.hitCycle[t.cycleCounter - 1]
                }
            }
            TargetState.CALLING_COPS -> {
                t.cycleCounter++
                if (t.cycleCounter == t.spec.hitCycle.size) {
                    spawnTarget("COP", 8)
                    triggerRoundEnd(RoundEndReason.ARREST)
                } else if (t.cycleCounter == t.spec.hitCycle.size + 8) {
                    targets.filterNotNull().firstOrNull { it.typeKey == "COP" }?.let { cop ->
                        cop.state = TargetState.BUST
                        cop.cycleCounter = 0
                        pendingSounds.add(SoundId.COP_CAR)
                    }
                }
                if (t.cycleCounter <= t.spec.hitCycle.size) {
                    t.currentMember = baseMem + t.spec.hitCycle[t.cycleCounter - 1]
                }
            }
            TargetState.RISING_AWAY -> {
                t.jesusVelocity -= 0.8
                t.y += (t.jesusVelocity / 15.0).toInt()
                if (t.y < -80) targets[slot] = null
            }
            else -> Unit
        }
    }

    private fun stepAirplane() {
        if (planeState == PlaneState.INACTIVE) return
        // Collision check with Joe (sprite 9)
        if (bomberMember != 0 && planeMember != 0) {
            val bRect = spriteRect(bomberMember, bomberH, bomberV)
            val pRect = spriteRect(planeMember, planeX, planeY)
            if (!bRect.intersect(pRect).isEmpty()) {
                strikeBomberByAirplane()
            }
        }
        val memW = archive.bitmaps[memPlaneL]?.width ?: 45
        when (planeState) {
            PlaneState.DELAYING -> {
                if (ticks - planeDelayStartTick > AIRPLANE_DELAY_TICKS) {
                    pendingSounds.add(SoundId.AIRPLANE)
                    planeState = PlaneState.FLYING
                }
            }
            PlaneState.FLYING, PlaneState.ASCENDING -> {
                planeCycle++
                if (planeCycle > AIRPLANE_FLY_LOOP.size) planeCycle = 1
                val frameOff = AIRPLANE_FLY_LOOP[planeCycle - 1]
                val speed = 2 + 2 * planeDifficulty
                if (planeGoingRight) {
                    planeMember = memPlaneR + frameOff
                    planeX += speed
                    if (planeX > stageWidth + memW) airplaneOffScreen()
                } else {
                    planeMember = memPlaneL + frameOff
                    planeX -= speed
                    if (planeX < -memW) airplaneOffScreen()
                }
                if (planeState == PlaneState.ASCENDING) {
                    planeY -= 2
                }
            }
            PlaneState.INACTIVE -> Unit
        }
    }

    private fun airplaneOffScreen() {
        planeDelayStartTick = ticks
        planeGoingRight = !planeGoingRight
        planeCycle = 0
        planeState = PlaneState.DELAYING
    }

    private fun stepTruck() {
        if (memTruck1 == 0 || !archive.bitmaps.containsKey(memTruck1)) return
        if (truckActive) {
            if (ticks - truckLastSwitchTick > TRUCK_SWITCH_INTERVAL_TICKS) {
                truckSwitch = 1 - truckSwitch
                truckLastSwitchTick = ticks
            }
            truckX -= TRUCK_SPEED_H
            if (truckX < TRUCK_END_H) truckActive = false
        } else if (ticks - truckLastStartTick > TRUCK_INTERVAL_TICKS) {
            truckLastStartTick = ticks
            truckBaseMember = if (rng.nextBoolean() || memTruck2 == 0) memTruck1 else memTruck2
            truckX = TRUCK_START_H
            truckSwitch = 0
            truckLastSwitchTick = ticks
            truckActive = true
        }
    }

    private fun triggerRoundEnd(reason: RoundEndReason) {
        if (roundReason == null) roundReason = reason
        if (!roundEnding) {
            roundEnding = true
            roundEndTick = ticks
        }
    }

    fun hitPercentage(): Int {
        val pct = (100.0 * hitsThisRound.toDouble() / AMMO_START_COUNT.toDouble()).toInt()
        return pct.coerceIn(0, 100)
    }

    fun gameOverMessage(): String {
        val idx = ((totalScore.toDouble() / ULTIMATE_HIGH_SCORE.toDouble()) * GAME_OVER_COMMENTS.size)
            .toInt()
            .coerceIn(1, GAME_OVER_COMMENTS.size)
        return "You finished the game with ${GAME_OVER_COMMENTS[idx - 1]} score."
    }

    fun spriteRect(memberNum: Int, locH: Int, locV: Int): RectI {
        val bm: BitmapInfo = archive.bitmaps[memberNum] ?: return RectI.ZERO
        val left = locH - bm.regX
        val top = locV - bm.regY
        return RectI(left, top, left + bm.width, top + bm.height)
    }

    private fun currentButtons(): List<ButtonDef> = when (screen) {
        GameScreen.SPLASH -> activityDb.activities[5]?.buttons.orEmpty()
        GameScreen.START -> activityDb.activities[1]?.buttons.orEmpty()
        GameScreen.TALLY -> activityDb.activities[11]?.buttons.orEmpty()
        GameScreen.GAME_OVER -> activityDb.activities[60]?.buttons.orEmpty()
        GameScreen.HIGH_SCORES -> listOf(
            ButtonDef(309, 230, 379, 258, "bu-ok1", 344, 244, "NORMAL", "SwitchActivities", 1, "RETURN")
        )
        GameScreen.RULES -> {
            val list = ArrayList<ButtonDef>()
            if (rulesPageIndex + 1 < rulesFrames.size) {
                list.add(ButtonDef(230, 177, 300, 205, "NwNextBttn", 265, 191, "NORMAL", "mAdvanceActivity", 0, "NONE"))
            }
            if (rulesPageIndex > 0) {
                list.add(ButtonDef(157, 177, 227, 205, "NwBackBttn", 192, 191, "NORMAL", "mRegressActivity", 0, "NONE"))
            }
            list.add(ButtonDef(84, 177, 154, 205, "NwCancelBttn", 119, 191, "NORMAL", "SwitchActivities", 1, "NONE"))
            list
        }
        GameScreen.PLAYING -> emptyList()
    }

    fun buildRenderFrame(): RenderFrame {
        val sprites = ArrayList<RenderSprite>()
        val texts = ArrayList<RenderText>()
        val buttons = currentButtons()

        when (screen) {
            GameScreen.SPLASH -> addScoreFrame(sprites, "SplashScreen")
            GameScreen.START -> addScoreFrame(sprites, "StartScreen")
            GameScreen.RULES -> {
                val lbl = rulesFrames.getOrElse(rulesPageIndex) { "Rules0" }
                addScoreFrame(sprites, lbl)
                // Draw dynamic buttons over the panel footer
                addButtonsToSprites(sprites, buttons)
            }
            GameScreen.PLAYING -> buildPlayingRenderList(sprites, texts)
            GameScreen.TALLY -> buildTallyRenderList(sprites, texts, buttons)
            GameScreen.GAME_OVER -> buildGameOverRenderList(sprites, texts, buttons)
            GameScreen.HIGH_SCORES -> buildHighScoresRenderList(sprites, texts, buttons)
        }

        return RenderFrame(
            screen = screen,
            stageWidth = stageWidth,
            stageHeight = stageHeight,
            sprites = sprites,
            texts = texts,
            activeButtons = buttons,
            score = totalScore,
            ammo = ammo,
            timerSec = timerSec,
            levelNumber = currentLevelIndex + 1,
            totalLevels = levels.size,
            soundsToPlay = pendingSounds.toList(),
        )
    }

    private fun addScoreFrame(dst: MutableList<RenderSprite>, label: String) {
        val fnum = archive.labels[label] ?: return
        for (sp in archive.frameSprites[fnum].orEmpty()) {
            if (sp.locH < -500 || sp.locV < -500) continue
            if (archive.bitmaps.containsKey(sp.memberNum)) {
                dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, sp.ink == 36, isRichText = false))
            } else if (archive.richTexts.containsKey(sp.memberNum)) {
                dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, transparentBg = true, isRichText = true))
            }
        }
    }

    private fun addButtonsToSprites(dst: MutableList<RenderSprite>, buttons: List<ButtonDef>) {
        for (btn in buttons) {
            if (!btn.isActive) continue
            val m = archive.memberNumberByName(btn.castName) ?: memOkFallback
            if (m != 0 && archive.bitmaps.containsKey(m)) {
                dst.add(RenderSprite(m, btn.locH, btn.locV, transparentBg = false))
            }
        }
    }

    private fun buildPlayingRenderList(dst: MutableList<RenderSprite>, texts: MutableList<RenderText>) {
        val fnum = archive.labels["RoofBomber1"]
        val scoreList = if (fnum != null) archive.frameSprites[fnum].orEmpty() else emptyList()

        // 1. Sky + billboard (channel 1) and HUD labels (channels 2, 4, 6)
        for (sp in scoreList) {
            if (sp.channel == 1 && archive.bitmaps.containsKey(sp.memberNum)) {
                dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, sp.ink == 36))
            } else if (sp.channel in listOf(2, 4, 6) && archive.richTexts.containsKey(sp.memberNum)) {
                dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, true, isRichText = true))
            }
        }

        // HUD values matching Stats Display Manager Obj (x=75, y=7/18/29)
        texts.add(RenderText(totalScore.toString(), 75, 16, 60, 0xFFFF99, 11f, bold = true))
        texts.add(RenderText(ammo.toString(), 75, 27, 60, 0xFFFF99, 11f, bold = true))
        texts.add(RenderText(timerSec.toString(), 75, 38, 60, 0xFFFF99, 11f, bold = true))

        // 2. Joe on the rooftop (channel 9 — behind the brick building!)
        if (bomberMember != 0 && archive.bitmaps.containsKey(bomberMember)) {
            dst.add(RenderSprite(bomberMember, bomberH, bomberV, transparentBg = true))
        }

        // 3. Brick building & street (channel 10)
        for (sp in scoreList) {
            if (sp.channel == 10 && archive.bitmaps.containsKey(sp.memberNum)) {
                dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, sp.ink == 36))
            }
        }

        // 4. Passing airplane (channel 15)
        if ((planeState == PlaneState.FLYING || planeState == PlaneState.ASCENDING) &&
            planeMember != 0 && archive.bitmaps.containsKey(planeMember)
        ) {
            dst.add(RenderSprite(planeMember, planeX, planeY, transparentBg = true))
        }

        // 5. Active ground & window targets (channels 19..28)
        for (t in targets) {
            if (t == null || t.floatingLayer) continue
            if (archive.bitmaps.containsKey(t.currentMember)) {
                dst.add(RenderSprite(t.currentMember, t.x, t.y, transparentBg = true))
            }
        }

        // 6. Active projectiles (channels 30..39)
        for (p in projectiles) {
            if (p == null) continue
            if (archive.bitmaps.containsKey(p.currentMember)) {
                dst.add(RenderSprite(p.currentMember, p.x, p.y, transparentBg = true))
            }
        }

        // 7. Foreground passing truck (channel 45)
        if (truckActive && archive.bitmaps.containsKey(truckBaseMember + truckSwitch)) {
            dst.add(RenderSprite(truckBaseMember + truckSwitch, truckX, TRUCK_V, transparentBg = true))
        }

        // 8. Floating Jesus layer (channel 46)
        for (t in targets) {
            if (t == null || !t.floatingLayer) continue
            if (archive.bitmaps.containsKey(t.currentMember)) {
                dst.add(RenderSprite(t.currentMember, t.x, t.y, transparentBg = true))
            }
        }

        // 9. Floating score popups (channels 50..59)
        for (pop in scorePopups) {
            texts.add(RenderText("+${pop.text}", pop.x, pop.y, 60, 0xFFFF00, 12f, bold = true))
        }
    }

    private fun buildTallyRenderList(
        dst: MutableList<RenderSprite>,
        texts: MutableList<RenderText>,
        buttons: List<ButtonDef>,
    ) {
        addScoreFrame(dst, "RoofTally")
        val reason = roundReason ?: RoundEndReason.TIME
        val portrait = memberOrZero(reason.portraitMemberName)
        if (portrait != 0 && archive.bitmaps.containsKey(portrait)) {
            dst.add(RenderSprite(portrait, 191, 135, transparentBg = false))
        }
        addButtonsToSprites(dst, buttons)

        val mins = levelTimeLimitSec / 60
        val secs = levelTimeLimitSec % 60
        val timeFmt = "$mins:${secs.toString().padStart(2, '0')}"

        texts.add(RenderText("${currentLevelIndex + 1}", 186, 95, 70, 0x000000, 11f, bold = true))
        texts.add(RenderText("${hitPercentage()}%", 186, 113, 70, 0x000000, 11f, bold = true))
        texts.add(RenderText("$totalScore", 186, 130, 70, 0x000000, 11f, bold = true))
        texts.add(RenderText(timeFmt, 186, 146, 70, 0x000000, 11f, bold = true))
        texts.add(RenderText(reason.message, 89, 186, 139, 0xFFFFFF, 10f, bold = false))
    }

    private fun buildGameOverRenderList(
        dst: MutableList<RenderSprite>,
        texts: MutableList<RenderText>,
        buttons: List<ButtonDef>,
    ) {
        addScoreFrame(dst, "GameOver")
        addButtonsToSprites(dst, buttons)
        texts.add(RenderText("$totalScore", 207, 117, 70, 0x000000, 11f, bold = true))
        texts.add(RenderText(gameOverMessage(), 123, 135, 138, 0x000000, 10f, bold = false))
    }

    private fun buildHighScoresRenderList(
        dst: MutableList<RenderSprite>,
        texts: MutableList<RenderText>,
        buttons: List<ButtonDef>,
    ) {
        // Draw building backdrop + panel + local top 10
        val fnum = archive.labels["StartScreen"]
        if (fnum != null) {
            for (sp in archive.frameSprites[fnum].orEmpty()) {
                if (sp.channel in 1..3 && archive.bitmaps.containsKey(sp.memberNum)) {
                    dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, sp.ink == 36))
                }
            }
        }
        addButtonsToSprites(dst, buttons)
        texts.add(RenderText("HIGH SCORES", 192, 76, 200, 0x000080, 13f, bold = true, centered = true))
        if (highScores.isEmpty()) {
            texts.add(RenderText("No local scores yet — drop some balloons!", 192, 120, 200, 0x000000, 10f, centered = true))
        } else {
            highScores.take(8).forEachIndexed { idx, entry ->
                val y = 92 + idx * 12
                texts.add(RenderText("${idx + 1}. ${entry.name}", 90, y, 130, 0x000000, 10f, bold = idx == 0))
                texts.add(RenderText("${entry.score}", 238, y, 60, 0x800000, 10f, bold = idx == 0))
            }
        }
    }

    private fun buildTargetSpecs(): Map<String, TargetSpec> = mapOf(
        "PINKWOMAN" to TargetSpec(
            stationary = false, locH = 0, locV = 204,
            leftBaseName = "LBoundPinkWoman1", rightBaseName = "RBoundPinkWoman1",
            walkOrEmerge = intArrayOf(0, 1, 2, 3),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(4, 4, 4, 4, 4, 4, 4),
            sound = SoundId.OOH, basePoints = 12,
        ),
        "GREENMAN" to TargetSpec(
            stationary = false, locH = 0, locV = 217,
            leftBaseName = "LBoundGreenMan1", rightBaseName = "RBoundGreenMan1",
            walkOrEmerge = intArrayOf(0, 1, 2, 3),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(4, 5, 6, 5, 6, 5, 6, 5, 6),
            sound = SoundId.SKATER_HIT, basePoints = 20,
        ),
        "SKATER" to TargetSpec(
            stationary = false, locH = 0, locV = 203,
            leftBaseName = "LBoundSkater1", rightBaseName = "RBoundSkater1",
            walkOrEmerge = intArrayOf(0, 0, 0, 0, 0, 0, 0, 1, 1, 2, 2),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(3, 3, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4),
            sound = SoundId.DUDE, basePoints = 11,
        ),
        "CAB" to TargetSpec(
            stationary = false, locH = 0, locV = 213,
            leftBaseName = "LBoundCab1", rightBaseName = "RBoundCab1",
            walkOrEmerge = intArrayOf(0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(),
            sound = SoundId.CAR_HIT, basePoints = 3,
        ),
        "COP" to TargetSpec(
            stationary = false, locH = 0, locV = 212,
            leftBaseName = "LBound Cop Car 1", rightBaseName = "RBound Cop Car 1",
            walkOrEmerge = intArrayOf(0, 0),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(
                1, 1, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3,
                2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3,
            ),
            sound = SoundId.COP_CAR, basePoints = 0,
        ),
        "OLDLADY" to TargetSpec(
            stationary = false, locH = 0, locV = 206,
            leftBaseName = "LBoundOldLady1", rightBaseName = "RBoundOldLady1",
            walkOrEmerge = intArrayOf(0, 0, 0, 1, 1, 1),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(
                2, 2, 2, 2, 3, 3, 3, 4, 4, 4, 3, 3, 3, 4, 4, 4, 3, 3, 5, 5, 5, 5, 5,
                6, 6, 7, 7, 6, 6, 7, 7, 6, 6, 7, 7, 6, 6, 7, 7, 6, 6, 7, 7, 6, 6, 7, 7,
                6, 6, 7, 7, 6, 6, 7, 7, 6, 6, 7, 7, 6, 6, 7, 7, 5, 5, 5, 8, 8, 8, 9,
            ),
            sound = SoundId.OLD_LADY, basePoints = 0,
        ),
        "BIKEMESSENGER" to TargetSpec(
            stationary = false, locH = 0, locV = 210,
            leftBaseName = "LBound Bike Messenger", rightBaseName = "RBound Bike Messenger",
            walkOrEmerge = intArrayOf(0, 0, 1, 1),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(2, 2, 3, 3, 4, 5, 6, 6, 7, 7, 6, 6, 7, 7, 6, 6, 7, 7, 6, 6, 7, 7),
            sound = SoundId.BIKE_HIT, basePoints = 17,
        ),
        "CLOWN" to TargetSpec(
            stationary = false, locH = 0, locV = 213,
            leftBaseName = "LBoundClown1", rightBaseName = "RBoundClown1",
            walkOrEmerge = intArrayOf(0, 0, 1, 1),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(2, 2, 2, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 5, 5),
            sound = SoundId.CLOWN_HIT, basePoints = 9,
        ),
        "MOMANDBABY" to TargetSpec(
            stationary = false, locH = 0, locV = 206,
            leftBaseName = "LBound Mom and Carriage", rightBaseName = "RBound Mom and Carriage",
            walkOrEmerge = intArrayOf(0, 0, 1, 1),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(2, 2, 2, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3),
            sound = SoundId.LADY_STROLLER, basePoints = 7,
        ),
        "REDJEEP" to TargetSpec(
            stationary = false, locH = 0, locV = 209,
            leftBaseName = "LBound Red Jeep", rightBaseName = "RBound Red Jeep",
            walkOrEmerge = intArrayOf(0, 0, 0, 0, 1, 1, 1, 1),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(2, 2, 2, 3, 3, 3, 4, 4, 4),
            sound = SoundId.ROGER, basePoints = 5,
        ),
        "STEVE" to TargetSpec(
            stationary = false, locH = 0, locV = 194,
            leftBaseName = "LBndSteve1", rightBaseName = "RBndSteve1",
            walkOrEmerge = intArrayOf(0, 1, 2, 3, 4, 5),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(6, 6, 6, 6, 6, 6, 6, 6, 6, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7),
            sound = SoundId.STEVE, basePoints = 20,
        ),
        "JGLENN" to TargetSpec(
            stationary = false, locH = 0, locV = 205,
            leftBaseName = "LBoundJnGlenn1", rightBaseName = "RBoundJnGlenn1",
            walkOrEmerge = intArrayOf(0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2, 3, 3, 3, 3, 3),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(
                4, 4, 4, 4, 5, 5, 5, 5, 6, 6, 7, 7, 8, 8, 7, 7, 8, 8, 7, 7, 8, 8, 9, 9,
                6, 6, 7, 7, 8, 8, 7, 7, 8, 8, 9, 9, 6, 6, 7, 7, 8, 8, 7, 7, 8, 8, 9, 9,
            ),
            sound = SoundId.JGLENN, basePoints = 30,
        ),
        "JESUS" to TargetSpec(
            stationary = false, locH = 0, locV = 195,
            leftBaseName = "LBoundJesus1", rightBaseName = "RBoundJesus1",
            walkOrEmerge = intArrayOf(0, 0, 0, 1, 1, 1),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(
                2, 2, 4, 4, 3, 3, 5, 5, 6, 6, 5, 5, 6, 5, 6, 6,
                7, 7, 6, 6, 7, 7, 6, 6, 7, 7, 8, 8,
            ),
            sound = SoundId.JESUS, basePoints = 20,
        ),
        "WILLYBROWNLIMO" to TargetSpec(
            stationary = false, locH = 0, locV = 212,
            leftBaseName = "LBndWBrownLimo1", rightBaseName = "RBndWBrownLimo1",
            walkOrEmerge = intArrayOf(0, 0, 0, 1, 1, 1),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(),
            sound = SoundId.CAR_HIT, basePoints = 2,
        ),
        "DOGGIE" to TargetSpec(
            stationary = false, locH = 0, locV = 228,
            leftBaseName = "LBndDoggie1", rightBaseName = "RBndDoggie1",
            walkOrEmerge = intArrayOf(0, 1, 2, 3, 4, 5),
            idleCycle = intArrayOf(),
            hitCycle = intArrayOf(6, 6, 6, 6, 6),
            sound = SoundId.DOGGIE, basePoints = 11,
        ),
        "PACGUY" to TargetSpec(
            stationary = true, locH = 83, locV = 232,
            leftBaseName = "PACGUY1", rightBaseName = "PACGUY1",
            walkOrEmerge = intArrayOf(0, 0, 0, 0, 1, 2, 3),
            idleCycle = intArrayOf(4, 4, 4, 4, 4, 4, 4, 5, 5, 5, 5, 4, 4, 4, 4, 6, 6, 6, 6, 6, 6),
            hitCycle = intArrayOf(7, 7, 7, 7, 3, 2, 1, 0, 0, 0, 0),
            sound = SoundId.HEY_CUT_THAT_OUT, basePoints = 25,
        ),
        "WINDOWGUY" to TargetSpec(
            stationary = true, locH = 87, locV = 102,
            leftBaseName = "Window Guy 1", rightBaseName = "Window Guy 1",
            walkOrEmerge = intArrayOf(0, 0, 1, 1),
            idleCycle = intArrayOf(2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3),
            hitCycle = intArrayOf(4, 4, 4, 4, 4, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0),
            sound = SoundId.WINDOW_KID_HIT, basePoints = 25,
        ),
        "WINDOWPILOT" to TargetSpec(
            stationary = true, locH = 87, locV = 102,
            leftBaseName = "Pilot Window Guy 1", rightBaseName = "Pilot Window Guy 1",
            walkOrEmerge = intArrayOf(0, 0, 1, 1, 2, 2),
            idleCycle = intArrayOf(
                5, 5, 5, 5, 4, 4, 4, 3, 3, 4, 5, 5, 5, 5, 4, 4, 4, 3, 3, 3, 3, 4, 4, 4,
                5, 5, 5, 5, 4, 4, 4, 3, 3, 4, 5, 5, 5, 5, 4, 4, 4, 3, 3, 3, 3, 4, 4, 4,
                5, 5, 5, 5, 4, 4, 4, 3, 3, 4, 5, 5, 5, 5, 4, 4, 4, 3, 3, 3, 3, 4, 4, 4,
            ),
            hitCycle = intArrayOf(6, 6, 6, 6, 6, 7, 7, 7, 7, 1, 1, 1, 1, 1),
            sound = SoundId.WINDOW_KID_HIT, basePoints = 70,
        ),
    )

    companion object {
        const val TICKS_PER_FRAME = 4
        const val AMMO_START_COUNT = 35
        const val MAX_PROJECTILES = 10
        const val MAX_TARGETS = 10
        const val BOMBER_START_H = 194
        const val BOMBER_START_V = 35
        const val BOMBER_LEFT_H = 19
        const val BOMBER_RIGHT_H = 340
        const val BOMBER_MAX_VEL = 12
        const val GROUND_V = 220
        const val AIRPLANE_BASE_V = 28
        const val AIRPLANE_DELAY_TICKS = 180
        const val SPAWN_CHECK_TICK_INTERVAL = 15
        const val ROUND_END_LINGER_TICKS = 180
        const val SCORE_POPUP_DURATION_TICKS = 60
        const val TRUCK_V = 215
        const val TRUCK_START_H = 481
        const val TRUCK_END_H = -97
        const val TRUCK_SPEED_H = 12
        const val TRUCK_INTERVAL_TICKS = 600
        const val TRUCK_SWITCH_INTERVAL_TICKS = 15
        const val PUPPY_PEE_STOP_H = 330
        const val WILLY_BONUS_POINTS = 150
        const val ULTIMATE_HIGH_SCORE = 30000

        val AWNING_RECT = RectI(197, 154, 247, 229)

        private val TURN_SEQ_VEL = intArrayOf(4, 8)
        private val TURN_SEQ_OFF = intArrayOf(1, 2)
        private val AIRPLANE_FLY_LOOP = intArrayOf(0, 0, 0, 1, 1, 1, 2, 2, 2)
        private val WILLY_WAVE_CYCLE = intArrayOf(
            2, 2, 1, 1, 1, 1, 5, 5, 6, 6,
            7, 7, 7, 7, 7, 8, 8, 8, 8, 8,
            7, 7, 7, 7, 7, 8, 8, 8, 8, 8,
            7, 7, 7, 7, 7, 8, 8, 8, 8, 8,
            7, 7, 7, 7, 7, 8, 8, 8, 8, 8,
            7, 7, 7, 7, 7, 6, 6, 5, 5, 1, 3, 4,
        )
        private val PUPPY_PEE_CYCLE = intArrayOf(
            7, 7, 7, 8, 8, 8, 9, 9, 9, 10, 10, 10,
            11, 11, 11, 12, 12, 12, 11, 11, 11, 12, 12, 12,
            11, 11, 11, 12, 12, 12, 11, 11, 10, 10, 9, 9, 8, 8, 7, 7,
        )
        private val GAME_OVER_COMMENTS = listOf(
            "an embarrassing", "a pathetic", "a lousy", "a lame", "a dull",
            "a mediocre", "an average", "a decent", "a good", "a respectable",
            "a great", "an awesome", "a jammin'", "a first rate", "a fantastic",
            "an outrageous", "an unreal",
        )
    }
}
