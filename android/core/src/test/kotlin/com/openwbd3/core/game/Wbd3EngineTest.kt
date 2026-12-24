package com.openwbd3.core.game

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class Wbd3EngineTest {
    private fun makeEngine(seed: Int = 42): Wbd3Engine {
        val arc = DcrArchive(SyntheticDcrBuilder.build(includeGameplaySprites = true))
        return Wbd3Engine(arc, rng = Random(seed))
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
    fun simulatesRealRetailDcrEndToEndIfPresent() {
        val path = System.getenv("WBD3_DCR") ?: return
        val file = File(path)
        if (!file.exists()) return
        val arc = DcrArchive(file.readBytes())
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
}
