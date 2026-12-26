package com.openwbd3.core.game

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun simulatesRealRetailWbd1EndToEndIfPresent() {
        val path = System.getenv("WBD1_DCR") ?: return
        val file = File(path)
        if (!file.exists()) return
        val arc = DcrArchive(file.readBytes())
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

    @Test
    fun simulatesRealRetailWbd2EndToEndIfPresent() {
        val path = System.getenv("WBD2_DCR") ?: return
        val file = File(path)
        if (!file.exists()) return
        val arc = DcrArchive(file.readBytes())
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
        val path = System.getenv("WBD4_DCR") ?: return
        val file = File(path)
        if (!file.exists()) return
        val arc = DcrArchive(file.readBytes())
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
