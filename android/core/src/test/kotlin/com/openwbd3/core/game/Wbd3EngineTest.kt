package com.openwbd3.core.game

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import com.openwbd3.core.dcr.retailArchive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class Wbd3EngineTest {
    private fun makeEngine(variant: GameVariant = GameVariant.WBD3, levelCount: Int = 1): Wbd3Engine {
        val arc = DcrArchive(SyntheticDcrBuilder.build(true, levelCount, variant))
        return Wbd3Engine(arc, rng = Random(42))
    }

    @Test
    fun eachAttemptGetsItsFullTimerRegardlessOfMenuTime() {
        val engine = makeEngine()
        repeat(14) { engine.stepFrame(InputState()) }
        engine.startNewGame()
        repeat(14) { engine.stepFrame(InputState()) }
        assertEquals(60, engine.timerSec)
        engine.stepFrame(InputState())
        assertEquals(59, engine.timerSec)
        engine.startLevel(0)
        repeat(60 * 15 - 1) { engine.stepFrame(InputState()) }
        assertEquals(1, engine.timerSec)
        assertNull(engine.roundReason)
        engine.stepFrame(InputState())
        assertEquals(RoundEndReason.TIME, engine.roundReason)
    }

    @Test
    fun restartingDiscardsOnlyTheCurrentAttemptsPoints() {
        val engine = makeEngine(levelCount = 2)
        fun scoreHit() {
            repeat(20) { engine.stepFrame(InputState(dragTargetH = 87)) }
            assertTrue(engine.spawnTarget("WINDOWGUY", 2))
            assertTrue(engine.dropProjectile())
            repeat(15) { engine.stepFrame(InputState()) }
        }
        engine.startNewGame()
        scoreHit()
        assertEquals(50, engine.totalScore)
        engine.startLevel(1)
        scoreHit()
        assertEquals(100, engine.totalScore)
        engine.startLevel(1)
        assertEquals(50, engine.totalScore)
        assertEquals(Wbd3Engine.AMMO_START_COUNT, engine.ammo)
        assertEquals(0, engine.hitsThisRound)
        scoreHit()
        repeat(70) { engine.stepFrame(InputState(right = true, shift = true)) }
        assertEquals(GameScreen.TALLY, engine.screen)
        assertEquals(100, engine.totalScore)
        engine.startLevel(1)
        assertEquals(50, engine.totalScore)
        engine.startNewGame()
        assertEquals(0, engine.totalScore)
    }

    @Test
    fun dragAllowsFineAdjustmentAndStopsOnRelease() {
        val engine = makeEngine()
        engine.startNewGame()
        val near = engine.bomberH - 2
        engine.stepFrame(InputState(dragTargetH = near))
        assertEquals(near, engine.bomberH)
        val far = near + 24
        repeat(3) { engine.stepFrame(InputState(dragTargetH = far)) }
        assertEquals(far, engine.bomberH)
        repeat(3) { engine.stepFrame(InputState()) }
        assertEquals(far, engine.bomberH)
    }

    @Test
    fun dragAndDuckRespectEachGamesRoof() {
        for (game in GameVariant.entries) {
            val engine = makeEngine(game)
            assertEquals(game, engine.gameVariant)
            engine.startNewGame()
            engine.stepFrame(InputState(duck = true))
            assertEquals(game != GameVariant.WBD4, engine.dropProjectile())
            repeat(40) { engine.stepFrame(InputState(dragTargetH = engine.stageWidth - 1)) }
            when (game) {
                GameVariant.WBD1, GameVariant.WBD2 -> {
                    assertFalse(engine.supportsDuck)
                    assertEquals(332, engine.bomberH)
                    assertNull(engine.roundReason)
                }
                GameVariant.WBD3, GameVariant.WBD4 -> {
                    assertTrue(engine.supportsDuck)
                    assertEquals(RoundEndReason.INJURED, engine.roundReason)
                }
            }
        }
    }

    @Test
    fun firstGameBrakesWithoutDuckingAndResetsEarnedPointsOnRetry() {
        val engine = makeEngine(GameVariant.WBD1)
        assertTrue(engine.handleStageTap(30, 20))
        assertEquals(GameScreen.PLAYING, engine.screen)
        repeat(4) { engine.stepFrame(InputState(right = true)) }
        val x = engine.bomberH
        repeat(4) { engine.stepFrame(InputState(right = true, duck = true)) }
        engine.stepFrame(InputState(duck = true, dragTargetH = 33))
        engine.stepFrame(InputState())
        assertEquals(x, engine.bomberH)
        assertFalse(engine.supportsDuck)
        assertTrue(engine.spawnTarget("PACGUY", 2))
        val base = engine.archive.memberNumberByName("PACGUY1")!!
        val targetX = engine.buildRenderFrame().sprites.first { it.memberNum == base }.locH
        repeat(36) { engine.stepFrame(InputState(dragTargetH = targetX)) }
        assertTrue(engine.dropProjectile())
        val sounds = (1..24).flatMap { engine.stepFrame(InputState()).soundsToPlay }
        assertTrue(SoundId.HEY_CUT_THAT_OUT in sounds)
        assertEquals(50, engine.totalScore)
        engine.startLevel(0)
        assertEquals(0, engine.totalScore)
        assertEquals(Wbd3Engine.AMMO_START_COUNT, engine.ammo)
        repeat(14) { engine.stepFrame(InputState()) }
        assertEquals(60, engine.timerSec)
    }

    @Test
    fun eachGameReachesScoresAndCanStartAfresh() {
        for (game in GameVariant.entries) {
            val regularLevels = if (game == GameVariant.WBD3) 10 else 5
            val engine = makeEngine(game, if (game == GameVariant.WBD4) 6 else regularLevels)
            val expectedVersion = when (game) {
                GameVariant.WBD1 -> 1217
                GameVariant.WBD3 -> 1223
                GameVariant.WBD2, GameVariant.WBD4 -> 1406
            }
            assertEquals(expectedVersion, engine.archive.dirVersion)
            assertEquals(expectedVersion == 1406, engine.archive.littleEndian)
            if (game == GameVariant.WBD3) engine.pressPrimaryAction()
            engine.pressPrimaryAction()
            repeat(regularLevels) { index ->
                assertEquals(GameScreen.PLAYING, engine.screen)
                assertEquals(index, engine.currentLevelIndex)
                assertEquals(60, engine.timerSec)
                repeat(60 * 15 + 46) { engine.stepFrame(InputState()) }
                assertEquals(RoundEndReason.TIME, engine.roundReason)
                if (game != GameVariant.WBD4 || index != 4) {
                    assertEquals(GameScreen.TALLY, engine.screen)
                    assertTrue(engine.handleStageTap(265, 191))
                }
            }
            assertEquals(GameScreen.GAME_OVER, engine.screen)
            engine.pressPrimaryAction()
            assertEquals(GameScreen.HIGH_SCORES, engine.screen)
            engine.pressPrimaryAction()
            assertEquals(GameScreen.START, engine.screen)
            engine.pressPrimaryAction()
            assertEquals(GameScreen.PLAYING, engine.screen)
            assertEquals(0, engine.currentLevelIndex)
            assertEquals(Wbd3Engine.AMMO_START_COUNT, engine.ammo)
        }
    }

    @Test
    fun wbd4BonusRequiresMoreThanFiveThousandPoints() {
        // Two sets of 20 hits at 125 points put us exactly on the boundary.
        for (extraHit in listOf(false, true)) {
            val engine = makeEngine(GameVariant.WBD4, levelCount = 6)
            for (level in 3..4) {
                engine.startLevel(level)
                repeat(8) { engine.stepFrame(InputState(dragTargetH = 143)) }
                repeat(if (extraHit && level == 4) 21 else 20) {
                    assertTrue(engine.spawnTarget("WINDOWGUY", 5))
                    assertTrue(engine.dropProjectile())
                    repeat(28) { engine.stepFrame(InputState()) }
                }
            }
            assertEquals(if (extraHit) 5125 else 5000, engine.totalScore)
            repeat(70) { engine.stepFrame(InputState(right = true, shift = true)) }
            if (!extraHit) {
                assertEquals(GameScreen.GAME_OVER, engine.screen)
                assertTrue(engine.missedBonusMessage.contains("more than 5,000"))
            } else {
                assertEquals(GameScreen.TALLY, engine.screen)
                engine.pressPrimaryAction()
                assertTrue(engine.isBonusRound())
            }
        }
    }

    @Test
    fun topTenShowsEveryQualifyingRank() {
        val engine = makeEngine()
        engine.setHighScores((1..11).map { HighScoreEntry("Player$it", it) })
        assertFalse(engine.qualifiesForHighScore(2))
        assertTrue(engine.qualifiesForHighScore(3))
        engine.openHighScores()
        val frame = engine.buildRenderFrame()
        val rows = frame.texts.filter { ". Player" in it.text }
        assertEquals(10, rows.size)
        assertEquals("1. Player11", rows.first().text)
        assertEquals("10. Player2", rows.last().text)
        assertTrue(rows.last().y < frame.activeButtons.single().top)
    }

    @Test
    fun bomberRespectsLeftClampAndFallsOffRightRoofEdge() {
        val engine = makeEngine()
        engine.startNewGame()
        assertEquals(GameScreen.PLAYING, engine.screen)

        // Run hard left -> clamps to BOMBER_LEFT_H without dying
        val leftInput = InputState(left = true, shift = true)
        repeat(30) { engine.stepFrame(leftInput) }
        assertEquals(Wbd3Engine.BOMBER_LEFT_H, engine.bomberH)
        assertEquals(null, engine.roundReason)

        // Run hard right -> exceeds BOMBER_RIGHT_H -> falls off building (#Injured)
        val rightInput = InputState(right = true, shift = true)
        var heardFall = false
        repeat(40) {
            val rf = engine.stepFrame(rightInput)
            if (SoundId.FALL_OFF_BUILDING in rf.soundsToPlay) heardFall = true
        }
        assertTrue("Expected fall crash sound when stepping off right edge", heardFall)
        assertEquals(RoundEndReason.INJURED, engine.roundReason)
    }

    @Test
    fun duckingLowersHitboxSafelyUnderAirplane() {
        val engine = makeEngine()
        engine.startNewGame()
        // Standing Joe overlaps airplane y-band [19, 38)
        val standRect = engine.spriteRect(engine.archive.memberNumberByName("Center Bomber")!!, 194, 35)
        val planeRect = engine.spriteRect(engine.archive.memberNumberByName("LBndPlane1")!!, 194, 28)
        assertTrue(!standRect.intersect(planeRect).isEmpty())

        // Ducking Joe (regY = -14 -> top = 35 - (-14) = 49) clears airplane cleanly!
        val duckRect = engine.spriteRect(engine.archive.memberNumberByName("Bomber_Duck")!!, 194, 35)
        assertTrue(duckRect.intersect(planeRect).isEmpty())
    }

    @Test
    fun projectileBlockedByAwningAndMissesOnGround() {
        val engine = makeEngine()
        engine.startNewGame()
        // Joe starts at x=194 (just left of awning [197..247]); move right into awning X zone
        val stepRight = InputState(right = true)
        repeat(3) { engine.stepFrame(stepRight) }
        assertTrue(engine.dropProjectile())
        assertEquals(Wbd3Engine.AMMO_START_COUNT - 1, engine.ammo)

        var hitAwning = false
        repeat(20) {
            val rf = engine.stepFrame(InputState())
            if (SoundId.AWNING_HIT in rf.soundsToPlay) hitAwning = true
        }
        assertTrue("Expected awning collision sound", hitAwning)
        assertEquals(0, engine.totalScore)
    }

    @Test
    fun hittingWindowGuyAwardsPointsAndDepletingAmmoEndsRound() {
        val engine = makeEngine()
        engine.startNewGame()
        // Position Joe directly above Window Guy (x=87, y=102) and let him come to a full stop
        val dragAim = InputState(dragTargetH = 87)
        repeat(20) { engine.stepFrame(dragAim) }
        repeat(4) { engine.stepFrame(InputState()) }
        assertEquals(87, engine.bomberH)
        assertTrue(engine.spawnTarget("WINDOWGUY", 2))
        assertTrue(engine.dropProjectile())

        var hitSound = false
        repeat(15) {
            val rf = engine.stepFrame(InputState())
            if (SoundId.WINDOW_KID_HIT in rf.soundsToPlay) hitSound = true
        }
        assertTrue("Expected WindowKidHit sound", hitSound)
        assertEquals(50, engine.totalScore) // 25 base * difficulty 2

        // Drop remaining ammo -> triggers #AMMO end -> transitions to RoofTally after 3s (45 frames)
        repeat(engine.ammo) {
            engine.dropProjectile()
            repeat(15) { engine.stepFrame(InputState()) }
        }
        assertEquals(RoundEndReason.AMMO, engine.roundReason)
        repeat(50) { engine.stepFrame(InputState()) }
        assertEquals(GameScreen.TALLY, engine.screen)
    }

    @Test
    fun highScoreRankingAndGameOverTierMessagesWork() {
        val engine = makeEngine()
        assertTrue(engine.gameOverMessage().contains("an embarrassing"))
        engine.recordHighScore("Vespera")
        assertEquals(1, engine.highScores.size)
        assertEquals("Vespera", engine.highScores[0].name)
    }

    @Test
    fun simulatesRealRetailWbd1EndToEndIfPresent() {
        val arc = retailArchive(GameVariant.WBD1)
        val engine = Wbd3Engine(arc, rng = Random(3))
        assertEquals(GameVariant.WBD1, engine.gameVariant)
        assertEquals(5, engine.levels.size)
        assertFalse(engine.supportsDuck)
        assertEquals(GameScreen.START, engine.screen)

        engine.startNewGame()
        assertEquals(GameScreen.PLAYING, engine.screen)

        // WBD1 clamps safely at x=332 without falling off the building
        repeat(40) { engine.stepFrame(InputState(right = true, shift = true)) }
        assertEquals(332, engine.bomberH)
        assertNull(engine.roundReason)

        // Spawn PacGuy (emerges at x=100 or x=300), move directly above him, drop egg, verify hit
        assertTrue(engine.spawnTarget("PACGUY", 2))
        val pacMem = arc.memberNumberByName("PACGUY1")!!
        val initialFrame = engine.buildRenderFrame()
        val pacSprite = initialFrame.sprites.first { it.memberNum in pacMem..(pacMem + 7) }
        assertTrue("Expected WBD1 PACGUY at x=100 or x=300, got ${pacSprite.locH}", pacSprite.locH == 100 || pacSprite.locH == 300)

        repeat(35) { engine.stepFrame(InputState(dragTargetH = pacSprite.locH)) }
        repeat(4) { engine.stepFrame(InputState()) }
        assertEquals(pacSprite.locH, engine.bomberH)
        assertTrue(engine.dropProjectile())
        var hitPac = false
        repeat(24) {
            val rf = engine.stepFrame(InputState())
            if (SoundId.HEY_CUT_THAT_OUT in rf.soundsToPlay) hitPac = true
            assertFalse(rf.supportsDuck)
            assertTrue(rf.sprites.isNotEmpty())
        }
        assertTrue("Expected retail WBD1 PACGUY hit", hitPac)
        assertEquals(50, engine.totalScore) // 25 base * difficulty 2
    }

    @Test
    fun simulatesRealRetailDcrEndToEndIfPresent() {
        val arc = retailArchive(GameVariant.WBD3)
        val engine = Wbd3Engine(arc, rng = Random(7))
        assertEquals(10, engine.levels.size)
        assertEquals(GameScreen.SPLASH, engine.screen)

        // Tap Play on SplashScreen -> StartScreen
        assertTrue(engine.handleStageTap(265, 191))
        assertEquals(GameScreen.START, engine.screen)

        // Tap Rules -> navigate forward & cancel back to Start
        assertTrue(engine.handleStageTap(119, 191))
        assertEquals(GameScreen.RULES, engine.screen)
        assertTrue(engine.handleStageTap(265, 191))
        assertEquals(1, engine.rulesPageIndex)
        assertTrue(engine.handleStageTap(119, 191))
        assertEquals(GameScreen.START, engine.screen)

        // Tap Start -> Level 1
        assertTrue(engine.handleStageTap(265, 191))
        assertEquals(GameScreen.PLAYING, engine.screen)
        assertEquals(1, engine.currentLevelIndex + 1)

        // Move over WindowGuy (x=87), spawn, drop, and verify hit on real retail geometry
        repeat(20) { engine.stepFrame(InputState(dragTargetH = 87)) }
        repeat(4) { engine.stepFrame(InputState()) }
        assertTrue(engine.spawnTarget("WINDOWGUY", 2))
        assertTrue(engine.dropProjectile())
        var scored = false
        repeat(15) {
            val rf = engine.stepFrame(InputState())
            if (SoundId.WINDOW_KID_HIT in rf.soundsToPlay) scored = true
            assertTrue(rf.sprites.isNotEmpty())
        }
        assertTrue("Expected retail WINDOWGUY hit", scored)
        assertEquals(50, engine.totalScore)
    }

    @Test
    fun simulatesRealRetailWbd2EndToEndIfPresent() {
        val arc = retailArchive(GameVariant.WBD2)
        val engine = Wbd3Engine(arc, rng = Random(11))
        assertEquals(GameVariant.WBD2, engine.gameVariant)
        assertEquals(5, engine.levels.size)
        assertFalse(engine.supportsDuck)
        assertEquals(GameScreen.START, engine.screen)

        engine.startNewGame()
        assertEquals(GameScreen.PLAYING, engine.screen)

        // WBD2 clamps at x=332 without falling off the building
        repeat(40) { engine.stepFrame(InputState(right = true, shift = true)) }
        assertEquals(332, engine.bomberH)
        assertNull(engine.roundReason)

        // Move over WindowGuy (x=87), spawn, drop, and verify hit
        repeat(35) { engine.stepFrame(InputState(dragTargetH = 87)) }
        repeat(4) { engine.stepFrame(InputState()) }
        assertEquals(87, engine.bomberH)
        assertTrue(engine.spawnTarget("WINDOWGUY", 2))
        assertTrue(engine.dropProjectile())
        var scored = false
        repeat(18) {
            val rf = engine.stepFrame(InputState())
            if (SoundId.WINDOW_KID_HIT in rf.soundsToPlay) scored = true
            assertFalse(rf.supportsDuck)
            assertTrue(rf.sprites.isNotEmpty())
        }
        assertTrue("Expected retail WBD2 WINDOWGUY hit", scored)
        assertEquals(30, engine.totalScore) // 15 base * difficulty 2
    }

    @Test
    fun simulatesRealRetailWbd4EndToEndIfPresent() {
        val arc = retailArchive(GameVariant.WBD4)
        val engine = Wbd3Engine(arc, rng = Random(19))
        assertEquals(GameVariant.WBD4, engine.gameVariant)
        assertEquals(6, engine.levels.size)
        assertEquals(500, engine.stageWidth)
        assertEquals(330, engine.stageHeight)
        assertTrue(engine.supportsDuck)
        assertEquals(GameScreen.SPLASH, engine.screen)

        // Splash screen renders embedded GIF89a artwork
        val splashFrame = engine.buildRenderFrame()
        assertTrue("Expected embedded GIF on WBD4 SplashFull", splashFrame.sprites.any { it.isEmbeddedGif })

        // Start Level 1 and verify Window Girl hit at x=143
        engine.startNewGame()
        assertEquals(GameScreen.PLAYING, engine.screen)
        repeat(25) { engine.stepFrame(InputState(dragTargetH = 143)) }
        repeat(4) { engine.stepFrame(InputState()) }
        assertEquals(143, engine.bomberH)
        assertTrue(engine.spawnTarget("WINDOWGUY", 2))
        assertTrue(engine.dropProjectile())
        var hitWindowGirl = false
        repeat(18) {
            val rf = engine.stepFrame(InputState())
            if (SoundId.WINDOW_GIRL_HIT in rf.soundsToPlay) hitWindowGirl = true
            assertTrue(rf.sprites.isNotEmpty())
        }
        assertTrue("Expected retail WBD4 WINDOWGUY hit", hitWindowGirl)
        assertEquals(50, engine.totalScore)

        // Level 6 Bonus Round (2x score + UFO / Mulder & Scully, ducking any RC biplane)
        engine.startLevel(5)
        assertEquals(6, engine.currentLevelIndex + 1)
        assertTrue(engine.spawnTarget("SPACESHIP", 6))
        var sawFadingUfo = false
        var sawFlippedAgent = false
        var planeDanger = false
        val planeMem = arc.memberNumberByName("RBndPlane1") ?: -10
        repeat(150) { f ->
            // Position Bill Gates at x=120, duck if a biplane appears, and drop water balloons on the UFO
            val rf = engine.stepFrame(InputState(dragTargetH = 120, duck = planeDanger))
            if (!planeDanger && f in 30..65 && f % 5 == 0) engine.dropProjectile()
            planeDanger = planeMem > 0 && rf.sprites.any { it.memberNum in planeMem..(planeMem + 2) }
            if (rf.sprites.any { it.blend in 1..99 }) sawFadingUfo = true
            if (rf.sprites.any { it.flipH }) sawFlippedAgent = true
        }
        assertTrue("Expected UFO beam-out blend fade in WBD4 Bonus Round", sawFadingUfo)
        assertTrue("Expected flipH sprite rendering for WBD4 Mulder/agents", sawFlippedAgent)

        // Right edge fall off > 437 -> INJURED
        engine.startLevel(0)
        repeat(55) { engine.stepFrame(InputState(right = true, shift = true)) }
        assertEquals(RoundEndReason.INJURED, engine.roundReason)
    }
}
