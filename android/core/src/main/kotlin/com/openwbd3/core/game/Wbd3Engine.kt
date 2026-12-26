package com.openwbd3.core.game

import com.openwbd3.core.db.ActivityDatabase
import com.openwbd3.core.db.ButtonDef
import com.openwbd3.core.db.LevelDef
import com.openwbd3.core.dcr.BitmapInfo
import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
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
    val wbd3Portrait: String,
    val wbd2Portrait: String,
) {
    AMMO("You ran out of stuff to throw.", "OutOfAmmoPic", "Ammo"),
    TIME("Lunch break's over!  You ran out of time.", "OutOfTimePic", "Time"),
    ARREST("You were arrested for your deviant behavior.", "ArrestedPic", "Arrest"),
    INJURED("Surgery is expensive.  Try to be more careful.", "InjuredPic", "Arrest"),
    ALIENATED("You've been alienated, Bill. Game Over!", "Alien_display", "Arrest"),
}

enum class SoundId(val castName: String) {
    // Shared / WBD1 / WBD2 / WBD3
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
    // WBD4 additions
    CLINTON_HIT("CLINTON_snd"),
    PAULA_HIT("PAULA_snd"),
    MONICA_HIT("MONICA_snd"),
    TRIPP_HIT("TRIPP_snd"),
    LING_HIT("LING_snd"),
    MADONNA_HIT("MADONNA_snd"),
    ELWAY_HIT("ELWAY_snd"),
    CARTMAN_HIT("CARTMAN_snd"),
    TELETUBBY_HIT("TELETUBBY_snd"),
    LAWNMOWER_HIT("LAWNMOWER_snd"),
    RODMAN_HIT("RODMAN_snd"),
    WINDOW_GIRL_HIT("WINDOW_GIRL_snd"),
    SCULLY_HIT("SCULLY_snd"),
    MULDER_HIT("MULDER_snd"),
    ALIEN_HIT("ALIEN_snd"),
    APPLE_HIT("GATES_APPLE_HIT_snd"),
    SHOOT("Splat.AIF"),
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
    val flipH: Boolean = false,
    val blend: Int = 100,
    val isEmbeddedGif: Boolean = false,
    val overrideWidth: Int = 0,
    val overrideHeight: Int = 0,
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
    val supportsDuck: Boolean = true,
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
 * Shared gameplay engine for all four 3D Joe Waterballoon Drop games.
 * Runs at Director's original 15 FPS clock (4 ticks per frame, 60 ticks/sec).
 */
class Wbd3Engine(
    val archive: DcrArchive,
    private val rng: Random = Random.Default,
) {
    val gameVariant: GameVariant = archive.detectGameVariant()
    val stageWidth: Int = archive.stageWidth
    val stageHeight: Int = archive.stageHeight
    val frameRate: Int = archive.frameRate.coerceAtLeast(1)

    val supportsBrake = gameVariant == GameVariant.WBD1
    val supportsDuck = gameVariant == GameVariant.WBD3 || gameVariant == GameVariant.WBD4

    val activityDb: ActivityDatabase = run {
        val candidates = listOf(
            "Main Activity DB Bonus Round Version",
            "Main Activity DB",
            "Main Activity DB NO Bonus Version",
        )
        val m = candidates.firstNotNullOfOrNull { archive.memberNumberByName(it) }
            ?: error("Main Activity DB not found in archive")
        val txt = archive.texts[m] ?: error("Main Activity DB text missing")
        ActivityDatabase.parse(txt)
    }

    val levels: List<LevelDef> = activityDb.levels

    // Variant-specific geometry constants (verified from decompiled Lingo)
    private val bomberRightLimitH: Int = when (gameVariant) {
        GameVariant.WBD1, GameVariant.WBD2 -> 332
        GameVariant.WBD3 -> BOMBER_RIGHT_H
        GameVariant.WBD4 -> 437
    }
    private val bomberStartV: Int = when (gameVariant) {
        GameVariant.WBD1 -> 32
        GameVariant.WBD4 -> 46
        else -> BOMBER_START_V
    }
    private val groundV: Int = when (gameVariant) {
        GameVariant.WBD4 -> 290
        else -> GROUND_V
    }
    private val awningRect: RectI = when (gameVariant) {
        GameVariant.WBD4 -> RectI(248, 185, 324, 282)
        else -> AWNING_RECT
    }
    private val ultimateHighScore: Int = when (gameVariant) {
        GameVariant.WBD1 -> 4000
        GameVariant.WBD4 -> 25000
        else -> ULTIMATE_HIGH_SCORE
    }

    var screen: GameScreen = if (gameVariant == GameVariant.WBD1 || gameVariant == GameVariant.WBD2) {
        GameScreen.START
    } else {
        GameScreen.SPLASH
    }
        private set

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
    var missedBonusMessage: String = ""
        private set

    var rulesPageIndex: Int = 0
        private set
    private val rulesFrames: List<String> = (0..14).map { "Rules$it" }.filter { archive.labels.containsKey(it) }

    val highScores: MutableList<HighScoreEntry> = mutableListOf()

    // Bomber Man state
    private enum class BomberState { IDLE, TURNING_LEFT, LEFT, STOP_FROM_LEFT, TURNING_RIGHT, RIGHT, STOP_FROM_RIGHT, DUCKING, DYING, ALIENATED }

    var bomberH: Int = BOMBER_START_H
        private set
    var bomberV: Int = bomberStartV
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
    private var levelStartTick: Int = 0
    private var scoreAtLevelStart: Int = 0
    private var lastSpawnCheckTick: Int = 0
    private var waveCursor: Int = 0
    private var generatedUniqueOnce: Boolean = false
    private var currentProjectileType: String = "EGG"
    private val recentWbd4Targets = ArrayDeque<String>()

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
    private enum class TargetState {
        MOVING, HIT, BUST, CALLING_COPS, WILLY_WAVE, PUPPY_PEE, RISING_AWAY,
        EMERGING, IDLE, RETREATING,
        FLEEING, JOBS_RUN, JOBS_THROW,
        UFO_TRANZ, XAGENTS_WALK,
    }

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
        val useFlipHForLeft: Boolean = false,
    )

    private data class XAgent(
        val isScully: Boolean,
        var x: Int,
        var y: Int,
        val direction: Int,
        val flipH: Boolean,
        val walkBaseMem: Int,
        val zapBaseMem: Int,
        var currentMember: Int,
        var state: Int = 0, // 0=WALK, 1=SHOOT, 2=FLIGHT, 3=MOVE_ON, 4=HIT, 5=ZAPPED
        var cycle: Int = 0,
        var waitTicks: Int = 0,
        var shootDelayTicks: Int = 90,
        var aimDir: Int = 1,
        // Upward X-Files balloon counter-attack
        var balloonActive: Boolean = false,
        var balloonSplatting: Boolean = false,
        var balloonCounter: Int = 0,
        var balloonStartX: Int = 0,
        var balloonStartY: Int = 0,
        var balloonXIncr: Int = 0,
        var balloonYIncr: Int = 0,
        var balloonX: Int = -1000,
        var balloonY: Int = -1000,
        var balloonMem: Int = 0,
    )

    private data class ActiveTarget(
        val typeKey: String,
        val spec: TargetSpec,
        var difficulty: Int,
        var goingRight: Boolean,
        val leftBaseMem: Int,
        val rightBaseMem: Int,
        var x: Int,
        var y: Int,
        var currentMember: Int,
        var state: TargetState,
        var flipH: Boolean = false,
        var blend: Int = 100,
        var cycleCounter: Int = 0,
        var eventCounter: Int = 0,
        var idleStartTick: Int = 0,
        var willyBeenHit: Boolean = false,
        var dogPees: Boolean = false,
        var dogHasPeed: Boolean = false,
        var jesusVelocity: Double = 0.0,
        var floatingLayer: Boolean = false,
        // WBD4 Jobs run/throw
        var jobsStartX: Int = 0,
        var jobsStepDist: Double = 0.0,
        // WBD4 UFO + Agents
        var smokeMember: Int = 0,
        var beamMember: Int = 0,
        var mulder: XAgent? = null,
        var scully: XAgent? = null,
    )

    private val targets = Array<ActiveTarget?>(MAX_TARGETS) { null }

    // Airplane hazard (WBD3 & WBD4)
    private enum class PlaneState { INACTIVE, FLYING, ASCENDING, DELAYING }

    private var planeState: PlaneState = PlaneState.INACTIVE
    private var planeGoingRight: Boolean = true
    private var planeX: Int = -254
    private var planeY: Int = AIRPLANE_BASE_V
    private var planeDifficulty: Int = 1
    private var planeCycle: Int = 0
    private var planeDelayStartTick: Int = 0
    private var planeMember: Int = 0
    private var planeFlipH: Boolean = false

    // WBD4 Jobs Apple counter-projectile
    private var appleActive: Boolean = false
    private var appleSplatting: Boolean = false
    private var appleCounter: Int = 0
    private var appleStartX: Int = 0
    private var appleStartY: Int = 191
    private var appleXIncr: Int = 0
    private var appleYIncr: Int = 0
    private var appleDir: Int = 1
    private var appleX: Int = -1000
    private var appleY: Int = -1000
    private var appleFlipH: Boolean = false
    private var appleMember: Int = 0

    // WBD4 Cartman Fart Cloud
    private var fartActive: Boolean = false
    private var fartX: Int = -1000
    private var fartY: Int = -1000
    private var fartSpawnTick: Int = 0
    private var fartLastTick: Int = 0
    private var fartBlend: Int = 100
    private var fartMember: Int = 0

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
    private val pendingSounds = ArrayList<SoundId>()

    // Resolved member numbers
    private val memCenterBomber = memberOrZero("Center Bomber")
    private val memBomberDuck = memberOrZero("Bomber_Duck")
    private val memBomberDie1 = memberOrZero("BomberDie1")
    private val memAlienBomber = memberOrZero("Alien")
    private val memTomato1 = memberOrZero("Tomato1")
    private val memEgg1 = memberOrZero("Egg1")
    private val memWaterBalloon1 = memberOrZero("Water_Balloon1")
    private val memPie1 = memberOrZero("Pie1")
    private val memPlaneL = memberOrZero("LBndPlane1").let { if (it != 0) it else memberOrZero("RBndPlane1") }
    private val memPlaneR = memberOrZero("RBndPlane1")
    private val memTruck1 = memberOrZero("Truck1")
    private val memTruck2 = memberOrZero("Truck2")
    private val memOkFallback = memberOrZero("bu-ok1").let { if (it != 0) it else memberOrZero("OK Button1") }
    private val memElwayPostHit = memberOrZero("Ellway20020")
    private val memJobsRun1 = memberOrZero("JobsRun1")
    private val memJobsThrow1 = memberOrZero("JobsThrow1")
    private val memMovingApple = memberOrZero("moving_apple")
    private val memFartL = memberOrZero("StinkyFartCloudL")
    private val memFartR = memberOrZero("StinkyFartCloudR")
    private val memMulderWalk = memberOrZero("MulderWalk0")
    private val memMulderZap = memberOrZero("1st MulderZapped")
    private val memScullyWalk = memberOrZero("ScullyWalk0")
    private val memScullyZap = memberOrZero("1st ScullyZapped")
    private val memXfilesBalloon = memberOrZero("Xfiles balloon")

    private val targetSpecs: Map<String, TargetSpec> = buildTargetSpecs()

    init {
        bomberMember = memCenterBomber
        planeMember = memPlaneL
    }

    private fun memberOrZero(name: String): Int = archive.memberNumberByName(name) ?: 0

    fun isBonusRound(): Boolean = gameVariant == GameVariant.WBD4 && (currentLevelIndex + 1) == 6

    fun setHighScores(entries: List<HighScoreEntry>) {
        val ranked = entries.sortedByDescending { it.score }.take(HIGH_SCORE_COUNT)
        highScores.clear()
        highScores.addAll(ranked)
    }

    fun qualifiesForHighScore(score: Int = totalScore): Boolean {
        if (score <= 0) return false
        return highScores.size < HIGH_SCORE_COUNT || score > (highScores.lastOrNull()?.score ?: 0)
    }

    fun recordHighScore(name: String): List<HighScoreEntry> {
        val clean = name.trim().ifEmpty { "PLAYER" }.take(16)
        setHighScores(highScores + HighScoreEntry(clean, totalScore))
        return highScores.toList()
    }

    fun startNewGame() {
        startLevel(0)
    }

    fun startLevel(levelIndex: Int) {
        if (levelIndex >= levels.size) {
            enterGameOver()
            return
        }
        val lv = levels[levelIndex]
        // A retry from either play or tally replays this level, not its points.
        if (levelIndex == 0) scoreAtLevelStart = 0
        else if (levelIndex != currentLevelIndex) scoreAtLevelStart = totalScore
        totalScore = scoreAtLevelStart
        currentLevelIndex = levelIndex
        missedBonusMessage = ""
        screen = GameScreen.PLAYING
        roundActive = true
        roundEnding = false
        roundReason = null
        ammo = AMMO_START_COUNT
        hitsThisRound = 0
        levelTimeLimitSec = lv.timeLimitSec
        timerSec = lv.timeLimitSec
        levelStartTick = ticks
        lastSpawnCheckTick = ticks
        waveCursor = 0
        generatedUniqueOnce = false
        currentProjectileType = lv.projectileType
        recentWbd4Targets.clear()

        bomberH = BOMBER_START_H
        bomberV = bomberStartV
        bomberState = BomberState.IDLE
        bomberVelH = 0
        bomberTurnCounter = 0
        bomberRunSwitch = false
        bomberMember = memCenterBomber

        projectiles.fill(null)
        targets.fill(null)
        scorePopups.clear()
        pendingSounds.clear()
        planeState = PlaneState.INACTIVE
        appleActive = false
        fartActive = false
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
            GameScreen.SPLASH -> if (gameVariant == GameVariant.WBD4) startNewGame() else openStartScreen()
            GameScreen.START -> startNewGame()
            GameScreen.PLAYING -> dropProjectile()
            GameScreen.TALLY -> advanceFromTally()
            GameScreen.GAME_OVER -> openHighScores()
            GameScreen.HIGH_SCORES -> openStartScreen()
            GameScreen.RULES -> {
                if (rulesPageIndex + 1 < rulesFrames.size) rulesPageIndex++ else openStartScreen()
            }
        }
    }

    private fun advanceFromTally() {
        if (currentLevelIndex + 1 < levels.size) {
            startLevel(currentLevelIndex + 1)
        } else {
            enterGameOver()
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
                5 -> if (gameVariant == GameVariant.WBD4) screen = GameScreen.SPLASH else openStartScreen()
                100 -> openRules(0)
                80 -> openHighScores()
                else -> openStartScreen()
            }
            "MADVANCEACTIVITY" -> when (screen) {
                GameScreen.TALLY -> advanceFromTally()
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
        if (gameVariant == GameVariant.WBD4 && bomberState == BomberState.DUCKING) return false
        val slot = projectiles.indexOfFirst { it == null }
        if (slot < 0) return false

        ammo--
        if (ammo < 1) {
            triggerRoundEnd(RoundEndReason.AMMO)
        }

        val (baseMem, frames) = when (currentProjectileType) {
            "TOMATO" -> memTomato1 to 7
            "WATER_BALLOON" -> memWaterBalloon1 to 7
            "PIE" -> memPie1 to 9
            "EGG" -> memEgg1 to if (gameVariant == GameVariant.WBD4) 9 else 7
            else -> memEgg1 to 7
        }
        val startX = bomberH + (bomberVelH / 2)
        val startY = bomberV
        val startVx = bomberVelH / 2
        projectiles[slot] = Projectile(
            type = currentProjectileType,
            baseMember = baseMem,
            totalFrames = frames,
            x = startX,
            y = startY,
            vx = startVx,
            vy = 0,
            currentMember = baseMem,
        )
        return true
    }

    fun stepFrame(input: InputState): RenderFrame {
        pendingSounds.clear()
        ticks += TICKS_PER_FRAME
        if (screen == GameScreen.PLAYING) {
            stepPlaying(input)
        }
        return buildRenderFrame()
    }

    private fun stepPlaying(input: InputState) {
        val remaining = levelTimeLimitSec - (ticks - levelStartTick) / 60
        if (remaining < timerSec) {
            timerSec = remaining.coerceAtLeast(0)
        } else if (ticks - lastSpawnCheckTick > SPAWN_CHECK_TICK_INTERVAL) {
            checkSpawnTarget()
        }
        if (timerSec == 0 && !roundEnding) {
            triggerRoundEnd(RoundEndReason.TIME)
        }

        val popIter = scorePopups.iterator()
        while (popIter.hasNext()) {
            val pop = popIter.next()
            if (ticks - pop.spawnTick > SCORE_POPUP_DURATION_TICKS) popIter.remove()
            else pop.y -= 1
        }

        stepBomber(input)
        for (i in projectiles.indices) projectiles[i]?.let { stepProjectile(i, it) }
        for (i in targets.indices) targets[i]?.let { stepTarget(i, it) }
        stepApple()
        stepFartCloud()
        stepTruck()

        if (roundEnding && (ticks - roundEndTick) > ROUND_END_LINGER_TICKS) {
            roundActive = false
            roundEnding = false
            if (gameVariant == GameVariant.WBD4 && currentLevelIndex == 4 && totalScore <= WBD4_BONUS_THRESHOLD) {
                missedBonusMessage = "Score more than 5,000 points to reach the Bonus Round."
                screen = GameScreen.GAME_OVER
            } else {
                screen = GameScreen.TALLY
                pendingSounds.add(SoundId.END_OF_LEVEL)
            }
        }
    }

    private fun checkSpawnTarget() {
        val lv = levels[currentLevelIndex]
        val activeCount = targets.count { it != null }
        if (roundActive && !roundEnding && activeCount < lv.maxTargets && rng.nextInt(3) == 0 && lv.waves.isNotEmpty()) {
            val wave = if (gameVariant == GameVariant.WBD4) {
                pickWbd4Wave(lv)
            } else {
                val w = lv.waves[waveCursor % lv.waves.size]
                waveCursor = (waveCursor + 1) % lv.waves.size
                w
            }
            spawnTarget(wave.targetType, wave.difficulty)
        }
        lastSpawnCheckTick = ticks
    }

    private fun pickWbd4Wave(lv: LevelDef): com.openwbd3.core.db.LevelWave {
        val distinct = lv.waves.map { it.targetType.uppercase() }.distinct().size
        val threshold = (WBD4_MAX_TYPES.getOrElse(currentLevelIndex) { distinct } - 1).coerceIn(1, maxOf(1, distinct - 1))
        for (attempt in 0 until 20) {
            val candidate = lv.waves[rng.nextInt(lv.waves.size)]
            val key = candidate.targetType.uppercase()
            if (key !in recentWbd4Targets) {
                recentWbd4Targets.addLast(key)
                while (recentWbd4Targets.size > threshold) recentWbd4Targets.removeFirst()
                return candidate
            }
        }
        return lv.waves[rng.nextInt(lv.waves.size)]
    }

    fun spawnTarget(typeName: String, difficulty: Int): Boolean {
        if (!roundActive || roundEnding) return false
        val key = typeName.uppercase()
        val uniqueOnceKey = if (gameVariant == GameVariant.WBD4) "TRIPP" else "JGLENN"
        if (key == uniqueOnceKey && generatedUniqueOnce) return false
        val spec = targetSpecs[key] ?: return false
        val slot = targets.indexOfFirst { it == null }
        if (slot < 0) return false

        val leftMem = memberOrZero(spec.leftBaseName)
        val rightMem = memberOrZero(spec.rightBaseName)
        if (leftMem == 0 && rightMem == 0) return false

        if (spec.stationary) {
            if (key == "WINDOWPILOT") launchAirplane(difficulty)
            val spawnX = if (gameVariant == GameVariant.WBD1 && key == "PACGUY") {
                if (rng.nextBoolean()) spec.locH else spec.locH - 200
            } else {
                spec.locH
            }
            targets[slot] = ActiveTarget(
                typeKey = key,
                spec = spec,
                difficulty = difficulty,
                goingRight = true,
                leftBaseMem = leftMem,
                rightBaseMem = rightMem,
                x = spawnX,
                y = spec.locV,
                currentMember = leftMem,
                state = TargetState.EMERGING,
                cycleCounter = 1,
            )
        } else {
            val goingRight = when (key) {
                "ELWAY" -> false
                "SPACESHIP" -> true
                else -> rng.nextBoolean()
            }
            val baseMem = if (goingRight) rightMem else leftMem
            val memW = archive.bitmaps[baseMem]?.width ?: 40
            val startX = if (goingRight) -memW else stageWidth + memW
            val flip = !goingRight && spec.useFlipHForLeft && key != "ELWAY"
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
                flipH = flip,
                cycleCounter = 1,
                dogPees = (key == "DOGGIE" && rng.nextInt(3) == 0),
            )
        }
        if (key == uniqueOnceKey) generatedUniqueOnce = true
        return true
    }

    private fun launchAirplane(difficulty: Int) {
        if (memPlaneR == 0 && memPlaneL == 0) return
        planeState = PlaneState.FLYING
        planeDifficulty = difficulty
        planeGoingRight = rng.nextBoolean()
        planeFlipH = (gameVariant == GameVariant.WBD4 && !planeGoingRight)
        planeMember = if (planeGoingRight) memPlaneR else memPlaneL
        planeY = AIRPLANE_BASE_V
        val w = archive.bitmaps[memPlaneL]?.width ?: 45
        planeX = if (planeGoingRight) -w else stageWidth + w
        planeCycle = 0
        pendingSounds.add(SoundId.AIRPLANE)
    }

    private fun stepBomber(input: InputState) {
        if (bomberState != BomberState.DYING && bomberState != BomberState.ALIENATED) {
            // The first game uses Down as a brake, even during a turn or drag.
            if (supportsBrake && input.duck) {
                bomberState = BomberState.IDLE
                bomberMember = memCenterBomber
                bomberVelH = 0
                bomberTurnCounter = 0
                return
            }
            val allowDuck = supportsDuck && input.duck
            val dragX = input.dragTargetH
            val wantLeft: Boolean
            val wantRight: Boolean
            if (dragX != null && !allowDuck) {
                val delta = dragX - bomberH
                wantLeft = delta < 0
                wantRight = delta > 0
            } else {
                wantLeft = input.left && !input.right
                wantRight = input.right && !input.left
            }

            when {
                allowDuck -> {
                    bomberState = BomberState.DUCKING
                    bomberMember = memBomberDuck
                }
                bomberState == BomberState.DUCKING && !allowDuck -> {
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
            BomberState.ALIENATED -> {
                bomberVelH = 0
                bomberMember = if (memAlienBomber != 0) memAlienBomber else 0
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
            BomberState.IDLE -> bomberVelH = 0
        }

        val speedMult = if (input.shift) 2 else 1
        val step = bomberVelH * speedMult
        val dragX = input.dragTargetH
        if (dragX != null && !(supportsDuck && input.duck) &&
            bomberState != BomberState.DYING && bomberState != BomberState.ALIENATED &&
            abs(dragX - bomberH) <= abs(step)
        ) {
            // Stop at the pointer so releasing it doesn't trigger keyboard coast.
            bomberH = dragX
            bomberVelH = 0
            bomberState = BomberState.IDLE
            bomberMember = memCenterBomber
        } else {
            bomberH += step
        }

        if (bomberH < BOMBER_LEFT_H) {
            bomberH = BOMBER_LEFT_H
            if (bomberState != BomberState.DYING && bomberState != BomberState.DUCKING && bomberState != BomberState.ALIENATED) {
                bomberState = BomberState.IDLE
                bomberMember = memCenterBomber
            }
            bomberVelH = 0
        } else if (bomberH > bomberRightLimitH && bomberState != BomberState.DYING && bomberState != BomberState.ALIENATED) {
            bomberH = bomberRightLimitH
            if (gameVariant == GameVariant.WBD1 || gameVariant == GameVariant.WBD2) {
                bomberState = BomberState.IDLE
                bomberMember = memCenterBomber
                bomberVelH = 0
            } else {
                bomberState = BomberState.DYING
                bomberVelH = 0
                bomberImpactTick = ticks - 10
                pendingSounds.add(SoundId.FALL_OFF_BUILDING)
                triggerRoundEnd(RoundEndReason.INJURED)
            }
        }
    }

    private fun strikeBomber(sound: SoundId) {
        if (bomberState == BomberState.DYING || bomberState == BomberState.ALIENATED) return
        bomberState = BomberState.DYING
        bomberMember = memBomberDie1
        bomberImpactTick = ticks
        bomberVelH = 0
        pendingSounds.add(sound)
        triggerRoundEnd(RoundEndReason.INJURED)
    }

    private fun alienateBomber() {
        if (bomberState == BomberState.ALIENATED || bomberState == BomberState.DYING) return
        bomberState = BomberState.ALIENATED
        bomberVelH = 0
        bomberMember = memAlienBomber
        pendingSounds.add(SoundId.ALIEN_HIT)
        triggerRoundEnd(RoundEndReason.ALIENATED)
    }

    private fun stepProjectile(slot: Int, p: Projectile) {
        if (!p.splatting) {
            if (p.y > groundV) {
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
        if (!awningRect.intersect(projRect).isEmpty()) {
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
        if (t.typeKey == "SPACESHIP") {
            if (t.state == TargetState.MOVING) {
                val rect = spriteRect(t.currentMember, t.x, t.y)
                if (!projRect.intersect(rect).isEmpty()) {
                    awardHit(t, scaleBonus(t.spec.basePoints * t.difficulty), t.spec.sound)
                    t.difficulty += 2
                    t.state = TargetState.HIT
                    t.cycleCounter = 0
                    return true
                }
            } else if (t.state == TargetState.XAGENTS_WALK) {
                t.mulder?.let { m ->
                    if (m.state < 4 && !projRect.intersect(spriteRect(m.currentMember, m.x, m.y)).isEmpty()) {
                        hitXAgent(m, SoundId.MULDER_HIT)
                        return true
                    }
                }
                t.scully?.let { s ->
                    if (s.state < 4 && !projRect.intersect(spriteRect(s.currentMember, s.x, s.y)).isEmpty()) {
                        hitXAgent(s, SoundId.SCULLY_HIT)
                        return true
                    }
                }
            }
            return false
        }

        val hittable = if (t.spec.stationary) {
            t.state == TargetState.EMERGING || t.state == TargetState.IDLE
        } else {
            t.state == TargetState.MOVING || t.state == TargetState.WILLY_WAVE ||
                t.state == TargetState.PUPPY_PEE || t.state == TargetState.FLEEING
        }
        if (!hittable) return false

        val tRect = spriteRect(t.currentMember, t.x, t.y)
        if (gameVariant == GameVariant.WBD4 && !t.spec.stationary) {
            if (tRect.right < 20 || tRect.left > stageWidth - 20) return false
        }
        val hit = projRect.intersect(tRect)
        if (hit.isEmpty()) return false

        if (t.spec.stationary) {
            awardHit(t, scaleBonus(t.spec.basePoints * t.difficulty), t.spec.sound)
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
            "JOBS" -> {
                awardHit(t, scaleBonus(t.spec.basePoints * t.difficulty), t.spec.sound)
                t.difficulty += 2
                t.state = TargetState.JOBS_RUN
                t.cycleCounter = 0
                val dest = if (t.x > stageWidth / 2) {
                    t.goingRight = false
                    t.flipH = true
                    50
                } else {
                    t.goingRight = true
                    t.flipH = false
                    stageWidth - 50
                }
                t.jobsStartX = t.x
                t.jobsStepDist = abs(t.x - dest).toDouble() / JOBS_RUN_LIST.size.toDouble()
                if (memJobsRun1 != 0) t.currentMember = memJobsRun1
            }
            "ELWAY" -> {
                awardHit(t, scaleBonus(t.spec.basePoints * t.difficulty), t.spec.sound)
                if (t.state == TargetState.FLEEING) {
                    t.difficulty += 6
                } else {
                    t.difficulty += 2
                    t.state = TargetState.HIT
                    t.cycleCounter = 0
                }
            }
            "WILLYBROWNLIMO" -> {
                if (t.state == TargetState.WILLY_WAVE) {
                    val collH = hit.left + (hit.right - hit.left) / 2
                    val offset = collH - t.x
                    val hitWilly = if (t.goingRight) (offset > -97 && offset < -51) else (offset > 51 && offset < 94)
                    if (t.cycleCounter < WILLY_WAVE_CYCLE.size - 5) t.cycleCounter = WILLY_WAVE_CYCLE.size - 5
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
                awardHit(t, scaleBonus(t.spec.basePoints * t.difficulty), t.spec.sound)
                t.difficulty += 2
                t.state = TargetState.HIT
                t.cycleCounter = 0
            }
        }
        return true
    }

    private fun hitXAgent(agent: XAgent, sound: SoundId) {
        hitsThisRound++
        val pts = scaleBonus(135)
        totalScore += pts
        pendingSounds.add(sound)
        val rect = spriteRect(agent.currentMember, agent.x, agent.y)
        spawnPopup(pts, rect.right, rect.top)
        agent.state = 4
        agent.cycle = 0
    }

    private fun scaleBonus(points: Int): Int = if (isBonusRound()) points * 2 else points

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
        if (t.typeKey == "SPACESHIP") {
            stepSpaceship(slot, t)
            return
        }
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

        // Special triggers for WBD3 Willy & Doggie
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

        // Half-speed slowdown for JGlenn (WBD3) / Tripp (WBD4) at difficulty 1
        t.eventCounter++
        if ((t.typeKey == "JGLENN" || t.typeKey == "TRIPP") && t.difficulty == 1 && (t.eventCounter % 2) != 0) {
            return
        }

        val baseMem = if (t.goingRight) t.rightBaseMem else t.leftBaseMem
        val memW = archive.bitmaps[baseMem]?.width ?: 40
        val moveStep = if (gameVariant == GameVariant.WBD1 || gameVariant == GameVariant.WBD2) {
            2 + 2 * t.difficulty
        } else {
            t.difficulty
        }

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
                t.flipH = !t.goingRight && t.spec.useFlipHForLeft && t.typeKey != "ELWAY"
                if (t.goingRight) {
                    t.x += moveStep
                    if (t.x > stageWidth + memW) targets[slot] = null
                } else {
                    t.x -= moveStep
                    if (t.x < -memW) targets[slot] = null
                }
            }
            TargetState.FLEEING -> {
                t.cycleCounter++
                if (t.cycleCounter > ELWAY_FLEE_CYCLE.size) t.cycleCounter = 1
                val fleeBase = if (memElwayPostHit != 0) memElwayPostHit else baseMem
                t.currentMember = fleeBase + ELWAY_FLEE_CYCLE[t.cycleCounter - 1]
                t.flipH = false
                t.x -= moveStep
                if (t.x < -memW) targets[slot] = null
            }
            TargetState.JOBS_RUN -> {
                t.cycleCounter++
                if (t.cycleCounter > JOBS_RUN_LIST.size) {
                    t.state = TargetState.JOBS_THROW
                    t.cycleCounter = 0
                    if (memJobsThrow1 != 0) t.currentMember = memJobsThrow1
                    launchApple(t.goingRight)
                } else {
                    t.currentMember = memJobsRun1 + JOBS_RUN_LIST[t.cycleCounter - 1]
                    val dx = (t.cycleCounter * t.jobsStepDist).toInt()
                    t.x = if (t.goingRight) t.jobsStartX + dx else t.jobsStartX - dx
                }
            }
            TargetState.JOBS_THROW -> {
                t.cycleCounter++
                if (t.cycleCounter > JOBS_THROW_LIST.size) {
                    t.state = TargetState.MOVING
                    t.cycleCounter = 0
                } else {
                    t.currentMember = memJobsThrow1 + JOBS_THROW_LIST[t.cycleCounter - 1]
                }
            }
            TargetState.HIT -> {
                t.cycleCounter++
                if (t.typeKey == "CARTMAN" && t.cycleCounter == t.spec.hitCycle.size - 1) {
                    spawnFartCloud(t.x, t.y, t.flipH)
                }
                if (t.cycleCounter > t.spec.hitCycle.size) {
                    when (t.typeKey) {
                        "JESUS" -> {
                            t.state = TargetState.RISING_AWAY
                            t.jesusVelocity = 0.0
                            t.floatingLayer = true
                        }
                        "JGLENN", "TRIPP" -> t.cycleCounter = 8
                        "ELWAY" -> {
                            t.state = TargetState.FLEEING
                            t.cycleCounter = 0
                        }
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

    private fun stepSpaceship(slot: Int, t: ActiveTarget) {
        val baseMem = t.rightBaseMem
        val memW = archive.bitmaps[baseMem]?.width ?: 80
        when (t.state) {
            TargetState.MOVING -> {
                t.cycleCounter++
                if (t.cycleCounter > t.spec.walkOrEmerge.size) t.cycleCounter = 1
                t.smokeMember = baseMem + t.spec.walkOrEmerge[t.cycleCounter - 1]
                t.x += t.difficulty
                if (t.x > stageWidth + memW) targets[slot] = null
            }
            TargetState.HIT -> {
                t.cycleCounter++
                if (t.cycleCounter > t.spec.hitCycle.size) {
                    t.cycleCounter = 0
                    t.beamMember = 0
                    t.state = TargetState.UFO_TRANZ
                } else {
                    t.beamMember = baseMem + t.spec.hitCycle[t.cycleCounter - 1]
                }
            }
            TargetState.UFO_TRANZ -> {
                t.blend -= 10
                if (t.blend < 10) {
                    t.blend = 0
                    t.smokeMember = 0
                    t.beamMember = 0
                    t.mulder = XAgent(
                        isScully = false, x = t.x, y = t.y, direction = -1, flipH = true,
                        walkBaseMem = memMulderWalk, zapBaseMem = memMulderZap,
                        currentMember = memMulderWalk, shootDelayTicks = rng.nextInt(60, 180),
                    )
                    t.scully = XAgent(
                        isScully = true, x = t.x, y = t.y, direction = 1, flipH = false,
                        walkBaseMem = memScullyWalk, zapBaseMem = memScullyZap,
                        currentMember = memScullyWalk, shootDelayTicks = rng.nextInt(60, 180),
                    )
                    t.state = TargetState.XAGENTS_WALK
                }
            }
            TargetState.XAGENTS_WALK -> {
                t.mulder?.let { stepXAgent(it) }
                t.scully?.let { stepXAgent(it) }
                val mDone = t.mulder == null || t.mulder!!.state == 5 || t.mulder!!.x < -80 || t.mulder!!.x > stageWidth + 80
                val sDone = t.scully == null || t.scully!!.state == 5 || t.scully!!.x < -80 || t.scully!!.x > stageWidth + 80
                if (mDone && sDone) targets[slot] = null
            }
            else -> Unit
        }
    }

    private fun stepXAgent(a: XAgent) {
        when (a.state) {
            0 -> { // WALK to edge
                a.cycle = (a.cycle % XAGENT_WALK.size) + 1
                a.x += 8 * a.direction
                a.currentMember = a.walkBaseMem + XAGENT_WALK[a.cycle - 1]
                if ((a.isScully && a.x > 390) || (!a.isScully && a.x < 15)) {
                    aimXAgent(a)
                    a.waitTicks = ticks
                    a.state = 1
                }
            }
            1 -> { // SHOOT windup
                aimXAgent(a)
                if (ticks - a.waitTicks > a.shootDelayTicks) {
                    pendingSounds.add(SoundId.SHOOT)
                    val pts = if (a.isScully) SCULLY_SHOOT_POINTS else MULDER_SHOOT_POINTS
                    val sp = pts[(a.aimDir - 1).coerceIn(0, 3)]
                    a.balloonStartX = sp.first
                    a.balloonStartY = sp.second
                    a.balloonXIncr = abs(bomberH - sp.first) / 5
                    a.balloonYIncr = abs(bomberV - sp.second) / 5
                    a.balloonCounter = 0
                    a.balloonActive = true
                    a.balloonSplatting = false
                    a.balloonMem = memXfilesBalloon
                    a.state = 2
                }
            }
            2 -> aimXAgent(a)
            3 -> { // MOVING_ON
                a.cycle = (a.cycle % XAGENT_WALK.size) + 1
                a.x += 8 * a.direction
                a.currentMember = a.walkBaseMem + XAGENT_WALK[a.cycle - 1]
            }
            4 -> { // HIT / ZAPPING
                a.cycle++
                if (a.cycle > XAGENT_ZAP.size) {
                    a.state = 5
                    a.x = -1000
                } else {
                    a.currentMember = a.zapBaseMem + XAGENT_ZAP[a.cycle - 1]
                }
            }
        }

        if (a.balloonActive) {
            a.balloonCounter++
            if (!a.balloonSplatting) {
                val dir = if (a.isScully) 1 else -1
                a.balloonX = a.balloonStartX - (a.balloonXIncr * a.balloonCounter * dir)
                a.balloonY = a.balloonStartY - (a.balloonYIncr * a.balloonCounter)
                a.balloonMem = memXfilesBalloon
                val bRect = spriteRect(bomberMember, bomberH, bomberV)
                val xRect = spriteRect(a.balloonMem, a.balloonX, a.balloonY)
                if (bomberMember != 0 && !bRect.intersect(xRect).isEmpty()) {
                    alienateBomber()
                    a.balloonSplatting = true
                    a.balloonCounter = 0
                } else if (a.balloonY < -40 || a.balloonCounter > 20) {
                    a.balloonActive = false
                    if (a.state == 2) a.state = 3
                }
            } else {
                if (a.balloonCounter < 7) {
                    a.balloonMem = memXfilesBalloon + a.balloonCounter
                } else {
                    a.balloonActive = false
                    if (a.state == 2) a.state = 3
                }
            }
        }
    }

    private fun aimXAgent(a: XAgent) {
        val dist = abs(bomberH - a.x)
        a.aimDir = when {
            dist < 25 -> 1
            dist < 150 -> 2
            dist < 300 -> 3
            else -> 4
        }
        val prefix = if (a.isScully) "ScullyShoot" else "MulderShoot"
        val m = memberOrZero("$prefix${a.aimDir}")
        if (m != 0) a.currentMember = m
    }

    private fun launchApple(fromRightSide: Boolean) {
        if (memMovingApple == 0) return
        appleActive = true
        appleSplatting = false
        appleCounter = 0
        appleStartX = if (fromRightSide) 460 else 39
        appleStartY = 191
        appleDir = if (fromRightSide) 1 else -1
        appleFlipH = fromRightSide
        appleXIncr = abs(bomberH - appleStartX) / 5
        appleYIncr = abs(bomberV - appleStartY) / 5
        appleX = appleStartX
        appleY = appleStartY
        appleMember = memMovingApple
    }

    private fun stepApple() {
        if (!appleActive) return
        appleCounter++
        if (!appleSplatting) {
            appleMember = memMovingApple
            appleX = appleStartX - (appleXIncr * appleCounter * appleDir)
            appleY = appleStartY - (appleYIncr * appleCounter)
            val bRect = spriteRect(bomberMember, bomberH, bomberV)
            val aRect = spriteRect(appleMember, appleX, appleY)
            if (bomberMember != 0 && !bRect.intersect(aRect).isEmpty()) {
                strikeBomber(SoundId.APPLE_HIT)
                appleSplatting = true
                appleCounter = 0
            } else if (appleY < -50 || appleCounter > 20) {
                appleActive = false
            }
        } else {
            if (appleCounter < 6) appleMember = memMovingApple + appleCounter
            else appleActive = false
        }
    }

    private fun spawnFartCloud(x: Int, y: Int, flipH: Boolean) {
        val m = if (flipH && memFartL != 0) memFartL else if (memFartR != 0) memFartR else memFartL
        if (m == 0) return
        fartActive = true
        fartX = x
        fartY = y
        fartSpawnTick = ticks
        fartLastTick = ticks
        fartBlend = 100
        fartMember = m
    }

    private fun stepFartCloud() {
        if (!fartActive) return
        if (ticks - fartLastTick > 12) {
            val elapsed = ticks - fartSpawnTick
            if (elapsed > 300) {
                fartActive = false
            } else {
                fartY -= 1
                fartBlend = (100 - (100 * elapsed / 300)).coerceIn(0, 100)
                fartLastTick = ticks
            }
        }
    }

    private fun stepAirplane() {
        if (planeState == PlaneState.INACTIVE) return
        if (bomberMember != 0 && planeMember != 0) {
            val bRect = spriteRect(bomberMember, bomberH, bomberV)
            val pRect = spriteRect(planeMember, planeX, planeY)
            if (!bRect.intersect(pRect).isEmpty()) {
                strikeBomber(SoundId.PLANE_CRASH)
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
                    planeFlipH = false
                    planeX += speed
                    if (planeX > stageWidth + memW) airplaneOffScreen()
                } else {
                    planeMember = memPlaneL + frameOff
                    planeFlipH = (gameVariant == GameVariant.WBD4)
                    planeX -= speed
                    if (planeX < -memW) airplaneOffScreen()
                }
                if (planeState == PlaneState.ASCENDING) planeY -= 2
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

    fun hitPercentage(): Int = (100.0 * hitsThisRound.toDouble() / AMMO_START_COUNT.toDouble()).toInt().coerceIn(0, 100)

    fun gameOverMessage(): String {
        val comments = if (gameVariant == GameVariant.WBD1) WBD1_GAME_OVER_COMMENTS else GAME_OVER_COMMENTS
        val ratio = totalScore.toDouble() / ultimateHighScore.toDouble()
        val idx = (ratio * comments.size).toInt().coerceIn(1, comments.size)
        return "You finished the game with ${comments[idx - 1]} score."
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
            ButtonDef(stageWidth - 75, stageHeight - 34, stageWidth - 5, stageHeight - 6, "bu-ok1", stageWidth - 40, stageHeight - 20, "NORMAL", "SwitchActivities", 1, "RETURN")
        )
        GameScreen.RULES -> {
            val tmpl = activityDb.activities[100]?.buttons
            val nextX = tmpl?.getOrNull(0)?.locH ?: 265
            val nextY = tmpl?.getOrNull(0)?.locV ?: 191
            val backX = tmpl?.getOrNull(1)?.locH ?: 192
            val cancelX = tmpl?.getOrNull(2)?.locH ?: 119
            val nextCast = tmpl?.getOrNull(0)?.castName ?: "NwNextBttn"
            val backCast = tmpl?.getOrNull(1)?.castName ?: "NwBackBttn"
            val cancelCast = tmpl?.getOrNull(2)?.castName ?: "NwCancelBttn"
            val list = ArrayList<ButtonDef>()
            if (rulesPageIndex + 1 < rulesFrames.size) {
                list.add(ButtonDef(nextX - 35, nextY - 14, nextX + 35, nextY + 14, nextCast, nextX, nextY, "NORMAL", "mAdvanceActivity", 0, "NONE"))
            }
            if (rulesPageIndex > 0) {
                list.add(ButtonDef(backX - 35, nextY - 14, backX + 35, nextY + 14, backCast, backX, nextY, "NORMAL", "mRegressActivity", 0, "NONE"))
            }
            list.add(ButtonDef(cancelX - 35, nextY - 14, cancelX + 35, nextY + 14, cancelCast, cancelX, nextY, "NORMAL", "SwitchActivities", 1, "NONE"))
            list
        }
        GameScreen.PLAYING -> emptyList()
    }

    fun buildRenderFrame(): RenderFrame {
        val sprites = ArrayList<RenderSprite>()
        val texts = ArrayList<RenderText>()
        val buttons = currentButtons()

        when (screen) {
            GameScreen.SPLASH -> {
                val lbl = if (archive.labels.containsKey("SplashFull")) "SplashFull" else "SplashScreen"
                addScoreFrame(sprites, texts, lbl, xmedColor = 0x000000)
                addButtonsToSprites(sprites, buttons)
            }
            GameScreen.START -> {
                val col = if (gameVariant == GameVariant.WBD2) 0xFFFFFF else 0x000000
                addScoreFrame(sprites, texts, "StartScreen", xmedColor = col)
                addButtonsToSprites(sprites, buttons)
            }
            GameScreen.RULES -> {
                val lbl = rulesFrames.getOrElse(rulesPageIndex) { "Rules0" }
                val col = if (gameVariant == GameVariant.WBD2) 0xFFFFFF else 0x000000
                addScoreFrame(sprites, texts, lbl, xmedColor = col)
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
            supportsDuck = supportsDuck,
        )
    }

    private fun addScoreFrame(
        dst: MutableList<RenderSprite>,
        texts: MutableList<RenderText>,
        label: String,
        xmedColor: Int = 0x000000,
    ) {
        val fnum = archive.labels[label] ?: return
        for (sp in archive.frameSprites[fnum].orEmpty()) {
            if (sp.locH < -500 || sp.locV < -500) continue
            when {
                archive.bitmaps.containsKey(sp.memberNum) ->
                    dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, sp.ink == 36 || sp.ink == 8))
                archive.richTexts.containsKey(sp.memberNum) ->
                    dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, true, isRichText = true))
                archive.embeddedGifs.containsKey(sp.memberNum) ->
                    dst.add(
                        RenderSprite(
                            sp.memberNum, sp.locH, sp.locV, false,
                            isEmbeddedGif = true, overrideWidth = sp.width, overrideHeight = sp.height,
                        )
                    )
                archive.xmedTexts.containsKey(sp.memberNum) -> {
                    val txt = archive.xmedTexts[sp.memberNum].orEmpty().trim()
                    if (txt.isNotEmpty()) {
                        texts.add(RenderText(txt, sp.locH, sp.locV + 10, sp.width.coerceAtLeast(100), xmedColor, 10f))
                    }
                }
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
        val hudColor = when (gameVariant) {
            GameVariant.WBD1 -> 0x0000FF
            GameVariant.WBD2 -> 0x000000
            else -> 0xFFFF99
        }

        // 1. Sky + billboard (channel 1) and HUD labels (channels 2, 4, 6)
        for (sp in scoreList) {
            if (sp.channel == 1 && archive.bitmaps.containsKey(sp.memberNum)) {
                dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, sp.ink == 36 || sp.ink == 8))
            } else if (sp.channel in listOf(2, 4, 6)) {
                if (archive.richTexts.containsKey(sp.memberNum)) {
                    dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, true, isRichText = true))
                } else if (archive.xmedTexts.containsKey(sp.memberNum)) {
                    val lbl = archive.xmedTexts[sp.memberNum].orEmpty().trim()
                    texts.add(RenderText(lbl, sp.locH, sp.locV + 10, 55, hudColor, 10.5f, bold = true))
                }
            }
        }

        // HUD values matching variant's Stats Display Manager Obj
        val (hx, hyScore, hyAmmo, hyTimer) = when (gameVariant) {
            GameVariant.WBD1 -> intArrayOf(65, 15, 26, 37)
            GameVariant.WBD2 -> intArrayOf(122, 15, 26, 37)
            GameVariant.WBD4 -> intArrayOf(94, 24, 35, 46)
            GameVariant.WBD3 -> intArrayOf(75, 16, 27, 38)
        }
        texts.add(RenderText(totalScore.toString(), hx, hyScore, 60, hudColor, 11f, bold = true))
        texts.add(RenderText(ammo.toString(), hx, hyAmmo, 60, hudColor, 11f, bold = true))
        texts.add(RenderText(timerSec.toString(), hx, hyTimer, 60, hudColor, 11f, bold = true))
        if (isBonusRound()) {
            texts.add(RenderText("BONUS 2X!", stageWidth / 2, 16, 120, 0xFF4444, 12f, bold = true, centered = true))
        }

        // 2. Joe / Bill on the rooftop (channel 8 in WBD1, channel 9 in WBD2/3/4 — behind the brick building!)
        if (bomberMember != 0 && archive.bitmaps.containsKey(bomberMember)) {
            dst.add(RenderSprite(bomberMember, bomberH, bomberV, transparentBg = true))
        }

        // 3. Brick building & street (channel 9 in WBD1, channel 10 in WBD2/3/4) + WBD4 awning sprite (channel 11)
        val buildingChans = if (gameVariant == GameVariant.WBD1) setOf(9) else setOf(10, 11)
        for (sp in scoreList) {
            if (sp.channel in buildingChans && archive.bitmaps.containsKey(sp.memberNum)) {
                dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, sp.ink == 36 || sp.ink == 8))
            }
        }

        // 4. Passing airplane (channel 15)
        if ((planeState == PlaneState.FLYING || planeState == PlaneState.ASCENDING) &&
            planeMember != 0 && archive.bitmaps.containsKey(planeMember)
        ) {
            dst.add(RenderSprite(planeMember, planeX, planeY, transparentBg = true, flipH = planeFlipH))
        }

        // 5. Active ground, window & UFO targets (channels 19..28, 61..67)
        for (t in targets) {
            if (t == null || t.floatingLayer) continue
            if (t.typeKey == "SPACESHIP") {
                if (t.smokeMember != 0 && archive.bitmaps.containsKey(t.smokeMember)) {
                    dst.add(RenderSprite(t.smokeMember, t.x, t.y, true, blend = t.blend))
                }
                if (t.blend > 0 && archive.bitmaps.containsKey(t.currentMember)) {
                    dst.add(RenderSprite(t.currentMember, t.x, t.y, true, blend = t.blend))
                }
                if (t.beamMember != 0 && archive.bitmaps.containsKey(t.beamMember)) {
                    dst.add(RenderSprite(t.beamMember, t.x, t.y, true))
                }
                listOfNotNull(t.mulder, t.scully).forEach { ag ->
                    if (ag.state < 5 && archive.bitmaps.containsKey(ag.currentMember)) {
                        dst.add(RenderSprite(ag.currentMember, ag.x, ag.y, true, flipH = ag.flipH))
                    }
                    if (ag.balloonActive && archive.bitmaps.containsKey(ag.balloonMem)) {
                        dst.add(RenderSprite(ag.balloonMem, ag.balloonX, ag.balloonY, true))
                    }
                }
            } else if (archive.bitmaps.containsKey(t.currentMember)) {
                dst.add(RenderSprite(t.currentMember, t.x, t.y, transparentBg = true, flipH = t.flipH))
            }
        }

        // WBD1 & WBD2 awning foreground overlay (channel 29)
        if (gameVariant == GameVariant.WBD1 || gameVariant == GameVariant.WBD2) {
            scoreList.firstOrNull { it.channel == 29 }?.let { sp ->
                if (archive.bitmaps.containsKey(sp.memberNum)) {
                    dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, true))
                }
            }
        }

        // 6. Active projectiles (channels 30..39) & Jobs apple (channel 60)
        for (p in projectiles) {
            if (p != null && archive.bitmaps.containsKey(p.currentMember)) {
                dst.add(RenderSprite(p.currentMember, p.x, p.y, transparentBg = true))
            }
        }
        if (appleActive && archive.bitmaps.containsKey(appleMember)) {
            dst.add(RenderSprite(appleMember, appleX, appleY, transparentBg = true, flipH = appleFlipH))
        }

        // 7. Foreground passing truck (channel 45) & Cartman Fart Cloud (channel 70)
        if (truckActive && archive.bitmaps.containsKey(truckBaseMember + truckSwitch)) {
            dst.add(RenderSprite(truckBaseMember + truckSwitch, truckX, TRUCK_V, transparentBg = true))
        }
        if (fartActive && archive.bitmaps.containsKey(fartMember)) {
            dst.add(RenderSprite(fartMember, fartX, fartY, transparentBg = true, blend = fartBlend))
        }

        // 8. Floating Jesus layer (channel 46)
        for (t in targets) {
            if (t != null && t.floatingLayer && archive.bitmaps.containsKey(t.currentMember)) {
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
        val labelColor = if (gameVariant == GameVariant.WBD1 || gameVariant == GameVariant.WBD2) 0xFFFFFF else 0x000000
        addScoreFrame(dst, texts, "RoofTally", xmedColor = labelColor)
        val reason = roundReason ?: RoundEndReason.TIME
        val useWbd12Portrait = (gameVariant == GameVariant.WBD1 || gameVariant == GameVariant.WBD2)
        val portraitName = if (useWbd12Portrait) reason.wbd2Portrait else reason.wbd3Portrait
        val portrait = memberOrZero(portraitName)
        if (portrait != 0 && archive.bitmaps.containsKey(portrait)) {
            val (px, py) = when (gameVariant) {
                GameVariant.WBD1, GameVariant.WBD2 -> 260 to 112
                GameVariant.WBD4 -> 241 to 165
                GameVariant.WBD3 -> 191 to 135
            }
            dst.add(RenderSprite(portrait, px, py, transparentBg = useWbd12Portrait))
        }
        addButtonsToSprites(dst, buttons)

        val mins = levelTimeLimitSec / 60
        val secs = levelTimeLimitSec % 60
        val timeFmt = "$mins:${secs.toString().padStart(2, '0')}"

        when (gameVariant) {
            GameVariant.WBD1, GameVariant.WBD2 -> {
                texts.add(RenderText("${currentLevelIndex + 1}", 189, 92, 70, 0xFFFF00, 11f, bold = true))
                texts.add(RenderText("${hitPercentage()}%", 189, 110, 70, 0xFFFF00, 11f, bold = true))
                texts.add(RenderText("$totalScore", 189, 127, 70, 0xFFFF00, 11f, bold = true))
                texts.add(RenderText(timeFmt, 189, 143, 70, 0xFFFF00, 11f, bold = true))
                texts.add(RenderText(reason.message, 87, 178, 135, 0xFFFFFF, 9.5f))
            }
            GameVariant.WBD4 -> {
                texts.add(RenderText("${currentLevelIndex + 1}", 241, 130, 70, 0x000000, 11f, bold = true))
                texts.add(RenderText("${hitPercentage()}%", 241, 148, 70, 0x000000, 11f, bold = true))
                texts.add(RenderText("$totalScore", 241, 165, 70, 0x000000, 11f, bold = true))
                texts.add(RenderText(timeFmt, 241, 181, 70, 0x000000, 11f, bold = true))
                texts.add(RenderText(reason.message, 120, 220, 139, 0xFFFFFF, 10f))
            }
            GameVariant.WBD3 -> {
                texts.add(RenderText("${currentLevelIndex + 1}", 186, 95, 70, 0x000000, 11f, bold = true))
                texts.add(RenderText("${hitPercentage()}%", 186, 113, 70, 0x000000, 11f, bold = true))
                texts.add(RenderText("$totalScore", 186, 130, 70, 0x000000, 11f, bold = true))
                texts.add(RenderText(timeFmt, 186, 146, 70, 0x000000, 11f, bold = true))
                texts.add(RenderText(reason.message, 89, 186, 139, 0xFFFFFF, 10f))
            }
        }
    }

    private fun buildGameOverRenderList(
        dst: MutableList<RenderSprite>,
        texts: MutableList<RenderText>,
        buttons: List<ButtonDef>,
    ) {
        val col = if (gameVariant == GameVariant.WBD1 || gameVariant == GameVariant.WBD2) 0xFFFFFF else 0x000000
        addScoreFrame(dst, texts, "GameOver", xmedColor = col)
        addButtonsToSprites(dst, buttons)
        when (gameVariant) {
            GameVariant.WBD1 -> {
                texts.add(RenderText("$totalScore", 189, 158, 70, 0xFFFF00, 11f, bold = true))
                texts.add(RenderText(gameOverMessage(), 87, 178, 135, 0xFFFFFF, 9.5f))
            }
            GameVariant.WBD2 -> {
                texts.add(RenderText("$totalScore", 189, 115, 70, 0xFFFF00, 11f, bold = true))
                texts.add(RenderText(gameOverMessage(), 87, 152, 135, 0xFFFFFF, 10f))
            }
            GameVariant.WBD4 -> {
                texts.add(RenderText("$totalScore", 93, 270, 70, 0x000000, 11f, bold = true))
                texts.add(RenderText(gameOverMessage(), 29, 286, 200, 0x000000, 10f))
                if (missedBonusMessage.isNotEmpty()) {
                    texts.add(RenderText(missedBonusMessage, 29, 310, 290, 0xAA0000, 9.5f, bold = true))
                }
            }
            GameVariant.WBD3 -> {
                texts.add(RenderText("$totalScore", 207, 117, 70, 0x000000, 11f, bold = true))
                texts.add(RenderText(gameOverMessage(), 123, 135, 138, 0x000000, 10f))
            }
        }
    }

    private fun buildHighScoresRenderList(
        dst: MutableList<RenderSprite>,
        texts: MutableList<RenderText>,
        buttons: List<ButtonDef>,
    ) {
        val fnum = archive.labels["StartScreen"]
        if (fnum != null) {
            for (sp in archive.frameSprites[fnum].orEmpty()) {
                if (sp.channel in 1..3 && archive.bitmaps.containsKey(sp.memberNum)) {
                    dst.add(RenderSprite(sp.memberNum, sp.locH, sp.locV, sp.ink == 36 || sp.ink == 8))
                }
            }
        }
        addButtonsToSprites(dst, buttons)
        val cx = stageWidth / 2
        val darkPlate = (gameVariant == GameVariant.WBD1 || gameVariant == GameVariant.WBD2)
        val headerColor = if (darkPlate) 0xFFFF00 else 0x000080
        val rowColor = if (darkPlate) 0xFFFFFF else 0x000000
        val scoreColor = if (darkPlate) 0x66FF99 else 0x800000
        val topY = if (gameVariant == GameVariant.WBD4) 110 else 76
        texts.add(RenderText("${gameVariant.displayName.uppercase()} TOP SCORES", cx, topY, stageWidth - 80, headerColor, 11f, bold = true, centered = true))
        if (highScores.isEmpty()) {
            texts.add(RenderText("No local scores yet!", cx, topY + 42, stageWidth - 80, rowColor, 10f, centered = true))
        } else {
            highScores.take(HIGH_SCORE_COUNT).forEachIndexed { idx, entry ->
                val y = topY + 16 + idx * 12
                texts.add(RenderText("${idx + 1}. ${entry.name}", cx - 95, y, 130, rowColor, 10f, bold = idx == 0))
                texts.add(RenderText("${entry.score}", cx + 48, y, 60, scoreColor, 10f, bold = idx == 0))
            }
        }
    }

    private fun buildTargetSpecs(): Map<String, TargetSpec> = when (gameVariant) {
        GameVariant.WBD1 -> buildWbd1TargetSpecs()
        GameVariant.WBD4 -> buildWbd4TargetSpecs()
        else -> buildWbd23TargetSpecs()
    }

    private fun buildWbd1TargetSpecs(): Map<String, TargetSpec> = mapOf(
        "PINKWOMAN" to TargetSpec(false, 0, 210, "LBoundPinkWoman1", "RBoundPinkWoman1",
            intArrayOf(0, 1, 2, 3), intArrayOf(), intArrayOf(4, 4, 4, 4, 4, 4, 4), SoundId.OOH, 12),
        "GREENMAN" to TargetSpec(false, 0, 225, "LBoundGreenMan1", "RBoundGreenMan1",
            intArrayOf(0, 1, 2, 3), intArrayOf(), intArrayOf(4, 5, 6, 5, 6, 5, 6, 5, 6), SoundId.SKATER_HIT, 20),
        "SKATER" to TargetSpec(false, 0, 211, "LBoundSkater1", "RBoundSkater1",
            intArrayOf(0, 0, 0, 0, 0, 0, 0, 1, 1, 2, 2), intArrayOf(),
            intArrayOf(3, 3, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4), SoundId.DUDE, 11),
        "CAB" to TargetSpec(false, 0, 218, "LBoundCab1", "RBoundCab1",
            intArrayOf(0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1), intArrayOf(), intArrayOf(), SoundId.CAR_HIT, 3),
        "COP" to TargetSpec(false, 0, 218, "LBound Cop Car 1", "RBound Cop Car 1",
            intArrayOf(0, 0), intArrayOf(),
            intArrayOf(1, 1, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3),
            SoundId.COP_CAR, 0),
        "OLDLADY" to TargetSpec(false, 0, 214, "LBoundOldLady1", "RBoundOldLady1",
            intArrayOf(0, 0, 0, 1, 1, 1), intArrayOf(),
            intArrayOf(
                2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 4, 4, 4, 4,
                5, 5, 6, 6, 5, 5, 6, 6, 5, 5, 6, 6, 5, 5, 6, 6, 5, 5, 6, 6,
                5, 5, 6, 6, 5, 5, 6, 6, 5, 5, 6, 6, 5, 5, 6, 6, 5, 5, 6, 6,
                4, 4, 4, 7, 7, 7, 8, 8, 8, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9,
            ),
            SoundId.OLD_LADY, 0),
        "PACGUY" to TargetSpec(true, 300, 242, "PACGUY1", "PACGUY1",
            intArrayOf(0, 0, 0, 0, 1, 2, 3),
            intArrayOf(4, 4, 4, 4, 4, 4, 4, 5, 5, 5, 5, 4, 4, 4, 4, 6, 6, 6, 6, 6, 6),
            intArrayOf(7, 7, 7, 7, 3, 2, 1, 0, 0, 0, 0), SoundId.HEY_CUT_THAT_OUT, 25),
    )

    private fun buildWbd4TargetSpecs(): Map<String, TargetSpec> = mapOf(
        "LING" to TargetSpec(false, 0, 238, "Ling1", "Ling1",
            intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7), intArrayOf(),
            intArrayOf(8, 8, 9, 9, 10, 10, 13, 13, 14, 14, 13, 13, 14, 14, 15, 15, 16, 16, 17, 17, 18, 18, 19, 19, 20, 20, 21, 21, 22, 22, 23, 23),
            SoundId.LING_HIT, 25, useFlipHForLeft = true),
        "MADONNA" to TargetSpec(false, 0, 279, "Madonna1", "Madonna1",
            intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7), intArrayOf(),
            intArrayOf(8, 9, 10, 15, 16, 15, 16, 15, 16, 17, 18, 19, 18, 19, 18, 19, 18, 19, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35),
            SoundId.MADONNA_HIT, 35, useFlipHForLeft = true),
        "LAWNMOWER" to TargetSpec(false, 0, 272, "Lawnmower1", "Lawnmower1",
            intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5), intArrayOf(),
            intArrayOf(6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13, 14, 14, 15, 15, 16, 16, 17, 17, 18, 18, 19, 19, 18, 18, 19, 19, 18, 18, 19, 19, 20, 20),
            SoundId.LAWNMOWER_HIT, 15, useFlipHForLeft = true),
        "PAULA" to TargetSpec(false, 0, 284, "PaulaWalk", "PaulaWalk",
            intArrayOf(0, 1, 2, 3, 4, 5, 6, 7), intArrayOf(),
            intArrayOf(8, 8, 8, 9, 9, 9, 10, 10, 10, 11, 11, 12, 12, 8, 8, 8, 9, 9, 9, 10, 10, 10, 11, 11, 12, 12),
            SoundId.PAULA_HIT, 20, useFlipHForLeft = true),
        "MONICA" to TargetSpec(false, 0, 284, "Monica1", "Monica1",
            intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7), intArrayOf(),
            intArrayOf(8, 8, 9, 9, 10, 10),
            SoundId.MONICA_HIT, 25, useFlipHForLeft = true),
        "TRIPP" to TargetSpec(false, 0, 283, "Tripp1", "Tripp1",
            intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7), intArrayOf(),
            intArrayOf(8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13, 14, 14, 15, 15, 16, 16, 17, 17, 18, 18),
            SoundId.TRIPP_HIT, 10, useFlipHForLeft = true),
        "CLINTON" to TargetSpec(false, 0, 286, "Clinton1", "Clinton1",
            intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7), intArrayOf(),
            intArrayOf(8, 9, 9, 9, 9, 9, 10, 10, 10, 10, 10, 11, 11, 11, 11, 11, 12, 12, 12, 12, 12),
            SoundId.CLINTON_HIT, 15, useFlipHForLeft = true),
        "RODMAN" to TargetSpec(false, 0, 269, "Rodman1", "Rodman1",
            intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7), intArrayOf(),
            intArrayOf(8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13, 14, 14, 15, 15, 16, 16, 17, 17, 18, 18, 19, 19, 20, 20, 20, 20, 22, 22, 23, 23, 24, 24, 25, 25),
            SoundId.RODMAN_HIT, 30, useFlipHForLeft = true),
        "CARTMAN" to TargetSpec(false, 0, 329, "Cartman1", "Cartman1",
            intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4), intArrayOf(),
            intArrayOf(5, 5, 5, 5, 7, 7, 7, 7, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13, 14, 14, 15, 15, 16, 16, 17, 17, 18, 18, 19, 19, 20, 20, 21, 21, 22, 22),
            SoundId.CARTMAN_HIT, 10, useFlipHForLeft = true),
        "TELETUBBY" to TargetSpec(false, 0, 303, "TeleTubby1", "TeleTubby1",
            intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7), intArrayOf(),
            intArrayOf(8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 11, 11, 12, 12, 11, 11, 12, 12, 11, 11, 12, 12, 11, 11, 12, 12, 11, 11, 12, 12, 20, 20, 21, 21, 22, 22, 23, 23),
            SoundId.TELETUBBY_HIT, 15, useFlipHForLeft = true),
        "ELWAY" to TargetSpec(false, 0, 270, "Elway1", "Elway1",
            intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8), intArrayOf(),
            intArrayOf(9, 9, 10, 10, 11, 11, 12, 12, 13, 13, 14, 14, 13, 13, 14, 14, 13, 13, 14, 14, 15, 16, 17, 18),
            SoundId.ELWAY_HIT, 5, useFlipHForLeft = false),
        "JOBS" to TargetSpec(false, 0, 265, "Jobs1", "Jobs1",
            intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7), intArrayOf(),
            intArrayOf(8, 8, 9, 9, 10, 10),
            SoundId.MISS, 50, useFlipHForLeft = true),
        "COP" to TargetSpec(false, 0, 296, "RBound Cop Car 1", "RBound Cop Car 1",
            intArrayOf(0, 0, 0, 1, 1, 1), intArrayOf(),
            intArrayOf(2, 2, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4),
            SoundId.COP_CAR, 0, useFlipHForLeft = true),
        "SPACESHIP" to TargetSpec(false, 0, 282, "SpaceShip", "SpaceShip",
            intArrayOf(1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6), intArrayOf(),
            intArrayOf(7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13, 14, 14, 15, 15, 16, 16, 17, 17, 18, 18, 19, 19, 20, 20, 21, 21),
            SoundId.MISS, 15, useFlipHForLeft = false),
        "WINDOWGUY" to TargetSpec(true, 143, 135, "Window Guy 1", "Window Guy 1",
            intArrayOf(0, 1),
            intArrayOf(2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3),
            intArrayOf(4, 4, 4, 4, 4, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0),
            SoundId.WINDOW_GIRL_HIT, 25),
        "WINDOWPILOT" to TargetSpec(true, 143, 135, "Pilot Window Guy 1", "Pilot Window Guy 1",
            intArrayOf(0, 1, 2),
            intArrayOf(5, 5, 5, 5, 4, 4, 4, 3, 3, 4, 5, 5, 5, 5, 4, 4, 4, 3, 3, 3, 3, 4, 4, 4),
            intArrayOf(6, 6, 6, 6, 6, 7, 7, 7, 7, 1, 1, 1, 1, 1),
            SoundId.WINDOW_GIRL_HIT, 70),
    )

    private fun buildWbd23TargetSpecs(): Map<String, TargetSpec> = mapOf(
        "PINKWOMAN" to TargetSpec(false, 0, 204, "LBoundPinkWoman1", "RBoundPinkWoman1",
            intArrayOf(0, 1, 2, 3), intArrayOf(), intArrayOf(4, 4, 4, 4, 4, 4, 4), SoundId.OOH, 12),
        "GREENMAN" to TargetSpec(false, 0, 217, "LBoundGreenMan1", "RBoundGreenMan1",
            intArrayOf(0, 1, 2, 3), intArrayOf(), intArrayOf(4, 5, 6, 5, 6, 5, 6, 5, 6), SoundId.SKATER_HIT, 20),
        "SKATER" to TargetSpec(false, 0, 203, "LBoundSkater1", "RBoundSkater1",
            intArrayOf(0, 0, 0, 0, 0, 0, 0, 1, 1, 2, 2), intArrayOf(),
            intArrayOf(3, 3, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4), SoundId.DUDE, 11),
        "CAB" to TargetSpec(false, 0, 213, "LBoundCab1", "RBoundCab1",
            intArrayOf(0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1), intArrayOf(), intArrayOf(), SoundId.CAR_HIT, 3),
        "COP" to TargetSpec(false, 0, 212, "LBound Cop Car 1", "RBound Cop Car 1",
            intArrayOf(0, 0), intArrayOf(),
            intArrayOf(1, 1, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3), SoundId.COP_CAR, 0),
        "OLDLADY" to TargetSpec(false, 0, 206, "LBoundOldLady1", "RBoundOldLady1",
            intArrayOf(0, 0, 0, 1, 1, 1), intArrayOf(),
            intArrayOf(2, 2, 2, 2, 3, 3, 3, 4, 4, 4, 3, 3, 3, 4, 4, 4, 3, 3, 5, 5, 5, 5, 5, 6, 6, 7, 7, 6, 6, 7, 7, 6, 6, 7, 7, 5, 5, 5, 8, 8, 8, 9),
            SoundId.OLD_LADY, 0),
        "BIKEMESSENGER" to TargetSpec(false, 0, 210, "LBound Bike Messenger", "RBound Bike Messenger",
            intArrayOf(0, 0, 1, 1), intArrayOf(),
            intArrayOf(2, 2, 3, 3, 4, 5, 6, 6, 7, 7, 6, 6, 7, 7, 6, 6, 7, 7, 6, 6, 7, 7), SoundId.BIKE_HIT, 17),
        "CLOWN" to TargetSpec(false, 0, 213, "LBoundClown1", "RBoundClown1",
            intArrayOf(0, 0, 1, 1), intArrayOf(),
            intArrayOf(2, 2, 2, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 5, 5), SoundId.CLOWN_HIT, 9),
        "MOMANDBABY" to TargetSpec(false, 0, 206, "LBound Mom and Carriage", "RBound Mom and Carriage",
            intArrayOf(0, 0, 1, 1), intArrayOf(),
            intArrayOf(2, 2, 2, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3, 4, 4, 3, 3), SoundId.LADY_STROLLER, 7),
        "REDJEEP" to TargetSpec(false, 0, 209, "LBound Red Jeep", "RBound Red Jeep",
            intArrayOf(0, 0, 0, 0, 1, 1, 1, 1), intArrayOf(),
            intArrayOf(2, 2, 2, 3, 3, 3, 4, 4, 4), SoundId.ROGER, 5),
        "STEVE" to TargetSpec(false, 0, 194, "LBndSteve1", "RBndSteve1",
            intArrayOf(0, 1, 2, 3, 4, 5), intArrayOf(),
            intArrayOf(6, 6, 6, 6, 6, 6, 6, 6, 6, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7), SoundId.STEVE, 20),
        "JGLENN" to TargetSpec(false, 0, 205, "LBoundJnGlenn1", "RBoundJnGlenn1",
            intArrayOf(0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2, 3, 3, 3, 3, 3), intArrayOf(),
            intArrayOf(4, 4, 4, 4, 5, 5, 5, 5, 6, 6, 7, 7, 8, 8, 7, 7, 8, 8, 7, 7, 8, 8, 9, 9), SoundId.JGLENN, 30),
        "JESUS" to TargetSpec(false, 0, 195, "LBoundJesus1", "RBoundJesus1",
            intArrayOf(0, 0, 0, 1, 1, 1), intArrayOf(),
            intArrayOf(2, 2, 4, 4, 3, 3, 5, 5, 6, 6, 5, 5, 6, 5, 6, 6, 7, 7, 6, 6, 7, 7, 8, 8), SoundId.JESUS, 20),
        "WILLYBROWNLIMO" to TargetSpec(false, 0, 212, "LBndWBrownLimo1", "RBndWBrownLimo1",
            intArrayOf(0, 0, 0, 1, 1, 1), intArrayOf(), intArrayOf(), SoundId.CAR_HIT, 2),
        "DOGGIE" to TargetSpec(false, 0, 228, "LBndDoggie1", "RBndDoggie1",
            intArrayOf(0, 1, 2, 3, 4, 5), intArrayOf(), intArrayOf(6, 6, 6, 6, 6), SoundId.DOGGIE, 11),
        "PACGUY" to TargetSpec(true, 83, 232, "PACGUY1", "PACGUY1",
            intArrayOf(0, 0, 0, 0, 1, 2, 3),
            intArrayOf(4, 4, 4, 4, 4, 4, 4, 5, 5, 5, 5, 4, 4, 4, 4, 6, 6, 6, 6, 6, 6),
            intArrayOf(7, 7, 7, 7, 3, 2, 1, 0, 0, 0, 0), SoundId.HEY_CUT_THAT_OUT, 25),
        "WINDOWGUY" to TargetSpec(true, 87, 102, "Window Guy 1", "Window Guy 1",
            intArrayOf(0, 0, 1, 1),
            intArrayOf(2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3, 2, 2, 3, 3),
            intArrayOf(4, 4, 4, 4, 4, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0),
            SoundId.WINDOW_KID_HIT, if (gameVariant == GameVariant.WBD2) 15 else 25),
        "WINDOWPILOT" to TargetSpec(true, 87, 102, "Pilot Window Guy 1", "Pilot Window Guy 1",
            intArrayOf(0, 0, 1, 1, 2, 2),
            intArrayOf(5, 5, 5, 5, 4, 4, 4, 3, 3, 4, 5, 5, 5, 5, 4, 4, 4, 3, 3, 3, 3, 4, 4, 4),
            intArrayOf(6, 6, 6, 6, 6, 7, 7, 7, 7, 1, 1, 1, 1, 1), SoundId.WINDOW_KID_HIT, 70),
    )

    companion object {
        private const val HIGH_SCORE_COUNT = 10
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
        const val WBD4_BONUS_THRESHOLD = 5000

        val AWNING_RECT = RectI(197, 154, 247, 229)

        private val WBD4_MAX_TYPES = intArrayOf(5, 8, 11, 13, 13, 16)
        private val TURN_SEQ_VEL = intArrayOf(4, 8)
        private val TURN_SEQ_OFF = intArrayOf(1, 2)
        private val AIRPLANE_FLY_LOOP = intArrayOf(0, 0, 0, 1, 1, 1, 2, 2, 2)
        private val ELWAY_FLEE_CYCLE = intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7)
        private val JOBS_RUN_LIST = intArrayOf(
            1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13, 14, 14,
        )
        private val JOBS_THROW_LIST = intArrayOf(
            0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 2, 2, 3, 3,
            -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
        )
        private val XAGENT_WALK = intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7)
        private val XAGENT_ZAP = intArrayOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4)
        private val SCULLY_SHOOT_POINTS = listOf(389 to 174, 353 to 176, 328 to 192, 311 to 214)
        private val MULDER_SHOOT_POINTS = listOf(32 to 164, 80 to 179, 108 to 200, 118 to 224)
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
        private val WBD1_GAME_OVER_COMMENTS = listOf(
            "a pathetic", "a lousy", "a mediocre", "a decent",
            "a good", "a great", "a fantastic", "an unreal",
        )
        private val GAME_OVER_COMMENTS = listOf(
            "an embarrassing", "a pathetic", "a lousy", "a lame", "a dull",
            "a mediocre", "an average", "a decent", "a good", "a respectable",
            "a great", "an awesome", "a jammin'", "a first rate", "a fantastic",
            "an outrageous", "an unreal",
        )
    }
}
