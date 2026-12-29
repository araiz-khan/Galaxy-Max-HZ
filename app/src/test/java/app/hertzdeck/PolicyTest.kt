package app.hertzdeck

import app.hertzdeck.core.*
import org.junit.Assert.*
import org.junit.Test

class PolicyTest {
    private val rates = listOf(10, 24, 48, 60, 96, 120)
    private val base = RateInput(Mode.ADAPTIVE, rates, RateProfile(48, 120, 120))

    @Test fun standardLeavesSystemAlone() = assertNull(Policy.rates(base.copy(mode = Mode.STANDARD)))
    @Test fun adaptiveUsesProfile() = assertEquals(RateTarget(48, 120), Policy.rates(base))
    @Test fun highIsConstant() = assertEquals(RateTarget(96, 96), Policy.rates(base.copy(mode = Mode.HIGH, profile = RateProfile(48, 120, 96))))
    @Test fun unsupportedRateSnapsDown() = assertEquals(RateTarget(48, 60), Policy.rates(base.copy(profile = RateProfile(50, 90, 120))))

    @Test fun idleDropsOnlyWithModAndNotInGamesOrDarkness() {
        assertEquals(120, Policy.rates(base.copy(idle = true))!!.max)
        val mod = base.copy(idle = true, adaptiveMod = true)
        assertEquals(48, Policy.rates(mod)!!.max)
        assertEquals(120, Policy.rates(mod.copy(holdRate = true))!!.max)
        assertEquals(120, Policy.rates(mod.copy(brightness = 20, brightnessThreshold = 50))!!.max)
    }

    @Test fun appRules() {
        assertEquals(RateTarget(60, 60), Policy.rates(base.copy(rule = AppRule(RuleKind.STATIC, max = 60), idle = true, adaptiveMod = true)))
        assertEquals(RateTarget(24, 96), Policy.rates(base.copy(rule = AppRule(RuleKind.ADAPTIVE, 24, 96))))
        assertEquals("rules only apply in adaptive mode", 120, Policy.rates(base.copy(mode = Mode.HIGH, rule = AppRule(RuleKind.STATIC, max = 60)))!!.max)
    }

    @Test fun capsWinAndNeverInvertRange() {
        assertEquals(RateTarget(60, 60), Policy.rates(base.copy(mode = Mode.HIGH, thermalCap = 60)))
        assertEquals(RateTarget(24, 24), Policy.rates(base.copy(typing = true, typingCap = 24)))
        assertEquals(RateTarget(48, 120), Policy.rates(base.copy(typing = false, typingCap = 24)))
    }

    @Test fun screenOffUsesLowest() {
        assertEquals(RateTarget(10, 10), Policy.rates(base.copy(screenOn = false, lowerWhenOff = true)))
        assertEquals(RateTarget(48, 120), Policy.rates(base.copy(screenOn = false)))
    }

    @Test fun ruleRoundTrip() {
        val r = AppRule(RuleKind.ADAPTIVE, 48, 96, 60)
        assertEquals(r, AppRule.decode(r.encode()))
        assertEquals(AppRule(), AppRule.decode("garbage"))
        assertEquals(AppRule(), AppRule.decode(null))
    }

    private val limit = Policy.ChargeConfig(true, 85, 75, false, 50, false, false, 42f, 4f)

    @Test fun chargeLimitHasHysteresis() {
        var s = Policy.ChargeState()
        fun step(level: Int) = Policy.charge(limit, s, true, level, 30f).also { s = it }.suspended
        assertFalse(step(84)); assertTrue(step(85)); assertTrue(step(80)); assertTrue(step(76)); assertFalse(step(75)); assertFalse(step(80))
        s = Policy.ChargeState(suspended = true)
        assertEquals("unplugging clears the state", Policy.ChargeState(), Policy.charge(limit, s, false, 90, 30f))
    }

    @Test fun heatHasCooldown() {
        val c = limit.copy(limitOn = false, heatOn = true)
        assertTrue(Policy.charge(c, Policy.ChargeState(), true, 50, 42f).hot)
        assertTrue(Policy.charge(c, Policy.ChargeState(hot = true), true, 50, 39f).hot)
        assertFalse(Policy.charge(c, Policy.ChargeState(hot = true), true, 50, 38f).hot)
    }

    @Test fun passThrough() {
        val c = limit.copy(passOn = true)
        assertFalse(Policy.charge(c, Policy.ChargeState(), true, 49, 30f).pass)
        assertTrue(Policy.charge(c, Policy.ChargeState(), true, 50, 30f).pass)
        val after = c.copy(passAfterMax = true)
        assertFalse(Policy.charge(after, Policy.ChargeState(), true, 70, 30f).pass)
        assertTrue(Policy.charge(after, Policy.ChargeState(), true, 85, 30f).pass)
        assertTrue(Policy.charge(after, Policy.ChargeState(pass = true), true, 84, 30f).pass)
    }

    @Test fun thermalCooldown() {
        assertTrue(Policy.thermalActive(2, 2, false, 0, 0, 60_000))
        assertTrue(Policy.thermalActive(1, 2, true, 1000, 30_000, 60_000))
        assertFalse(Policy.thermalActive(1, 2, true, 1000, 61_000, 60_000))
        assertFalse(Policy.thermalActive(1, 2, false, 1000, 1000, 60_000))
    }

    @Test fun scheduleWindows() {
        assertTrue(Policy.inWindow(60, 0, 120)); assertFalse(Policy.inWindow(120, 0, 120))
        assertTrue(Policy.inWindow(1400, 1320, 420)); assertTrue(Policy.inWindow(10, 1320, 420)); assertFalse(Policy.inWindow(600, 1320, 420))
    }

    @Test fun speeds() {
        assertEquals("0" to "kB/s", Policy.formatSpeed(0, false))
        assertEquals("1.5" to "MB/s", Policy.formatSpeed(1_500_000, false))
        assertEquals("12.0" to "Mb/s", Policy.formatSpeed(1_500_000, true))
        assertEquals("1.0" to "MB/s", Policy.formatSpeed(999_900, false))
    }

    @Test fun resolutions() {
        assertEquals(listOf("WQHD+" to (1440 to 3120), "FHD+" to (1080 to 2340), "HD+" to (720 to 1560)), Policy.resolutions(1440, 3120))
        assertEquals(1080 to 2340, Policy.resolutions(2340, 1080).first().second)
    }

    @Test fun parsing() {
        assertEquals(listOf(24, 48, 60, 120), Policy.parseRates("120,60,24, 48"))
        assertEquals(emptyList<Int>(), Policy.parseRates(null))
    }

    @Test fun dozeIntervals() {
        assertEquals("3600000", Policy.dozeConstants(60)["idle_to"])
        assertEquals("86400000", Policy.dozeConstants(0)["max_idle_to"])
    }

    @Test fun hiddenLowRateIsOnlyUsedBelowTheListedOnes() {
        assertEquals(48, Policy.hiddenLow(60, listOf(48, 60, 96)))
        assertNull(Policy.hiddenLow(48, listOf(48, 60, 96)))
        assertNull(Policy.hiddenLow(60, emptyList()))
        assertEquals("Galaxy S20", 48, Policy.hiddenLow(60, Policy.parseRates("60,48")))
    }
}
