package com.chargetune.tuner

import com.chargetune.tuner.core.*
import org.junit.Assert.*
import org.junit.Test

class ChargeModuleTest {
    private fun parse(text: String, code: Int = 0) = ChargeModule.parse(Shell.Result(code, text, ""))
    private fun read(text: String) = requireNotNull(parse("ct=1\nok=1\nerror=none\n$text\n"))
    private val qti = read("driver=qti\nmax_ma=1500\nmax_w=6\nma=750\nenabled=1\nmanual=1\nbase_ma=1250\nsaved=1")
    private val oplus = read("driver=oplus\npercent=80\nwatts=15\nmax_w=120\nbase_w=30\nbase_pct=80\nmanual=1")

    @Test fun standaloneQueueFollowsLiveConnectionAndOldModulesStillWork() {
        val idle = read("driver=qti\nmax_ma=2500\nmax_w=9\nqueue=idle\nstatus=Discharging")
        assertEquals("queue watts 8", ModuleAction.Watts(8).command(idle))
        assertEquals("queue current 1500", ModuleAction.Current(1500).command(idle))
        assertEquals("current 1500", ModuleAction.Current(1500).command(idle.copy(chargeStatus = "Charging")))
        assertEquals("watts 5", ModuleAction.Watts(5).command(qti))
        assertEquals("queue watts 15 70", ModuleAction.Watts(15,70).command(oplus.copy(queueState = "idle")))
        assertTrue(runCatching { ModuleAction.CancelQueued.command(idle) }.isFailure)
        val pending = read("driver=none\nqueue=pending\nqueue_amount=14\nqueue_kind=watts\nqueue_pct=80\nworker=1")
        assertEquals("14 W · 80%", pending.queuedText)
        assertEquals("cancel", ModuleAction.CancelQueued.command(pending))
        assertTrue(pending.queueNote!!.contains("14 W"))
        assertTrue(read("driver=none\nqueue=failed\nqueue_error=range").queueNote!!.contains("范围"))
    }

    @Test fun staleClientsCannotOverwriteAChangedTargetOrCancelANewReservation() {
        val request = ModuleAction.Watts(5)
        assertFalse(request.sameRequest(qti, qti.copy(baseMa = 1500)))
        assertFalse(request.sameRequest(qti, qti.copy(driver = ChargeDriver.MCA)))
        assertFalse(request.sameRequest(qti, qti.copy(queueState = "pending", queueAmount = 5)))
        assertTrue(request.sameRequest(qti, qti.copy(temperature = 43f, ma = 650, stage = "hot")))
        val queued = qti.copy(queueState = "pending", queueAmount = 5)
        assertFalse(ModuleAction.CancelQueued.sameRequest(queued, queued.copy(queueAmount = 3)))
        assertTrue(ModuleAction.CancelQueued.sameRequest(queued, queued.copy(driver = ChargeDriver.NONE)))
        val profile = qti.copy(thermal = HeatMode.CUSTOM, thresholds = Thresholds(40, 48, 75, 55))
        assertFalse(ModuleAction.Thermal(HeatMode.OFF).sameRequest(profile,
            profile.copy(thresholds = Thresholds(41, 52, 75, 55))))
    }

    @Test fun onlySuccessfulAbsenceSelectsDirectDriver() {
        assertNull(parse("ct_absent\n"))
        assertEquals("disabled", parse("ct_disabled")!!.error)
        assertEquals("io", parse("ct_absent", 124)!!.error)
        assertEquals("io", parse("")!!.error)
        assertFalse(parse("ct=1\nok=1\ndriver=oplus", 1)!!.ok)
        assertFalse(read("driver=future").ok)
        assertFalse(read("driver=qti\ndriver=oplus").ok)
        assertEquals("busy", parse("ct=1\nok=0\nerror=busy", 1)!!.error)
    }

    @Test fun qtiUsesDynamicCeilingsAndKeepsManualAndEffectiveValuesSeparate() {
        assertEquals(1250, qti.baseMa)
        assertEquals(750, qti.ma)
        assertEquals("current 1500", ModuleAction.Current(1500).command(qti))
        assertEquals("watts 6", ModuleAction.Watts(6).command(qti))
        assertThrows(IllegalArgumentException::class.java) { ModuleAction.Current(1501).command(qti) }
        assertThrows(IllegalArgumentException::class.java) { ModuleAction.Watts(7).command(qti) }
        assertThrows(IllegalArgumentException::class.java) { ModuleAction.Watts(3, 40).command(qti) }
        val noVoltage = read("driver=qti\nmax_w=0\nmax_ma=5000\ntemp=\nuv=")
        assertThrows(IllegalArgumentException::class.java) { ModuleAction.Watts(1).command(noVoltage) }
        assertEquals(3000, noVoltage.maxMa)
        assertEquals("restore", ModuleAction.Restore.command(qti))
    }

    @Test fun slowChargeRequiresPowerAndPercent() {
        assertEquals(30, oplus.baseW)
        assertEquals(15, oplus.watts)
        assertEquals("watts 120 100", ModuleAction.Watts(120, 100).command(oplus))
        assertThrows(IllegalArgumentException::class.java) { ModuleAction.Watts(121, 85).command(oplus) }
        assertThrows(IllegalArgumentException::class.java) { ModuleAction.Watts(1).command(oplus) }
        assertThrows(IllegalArgumentException::class.java) { ModuleAction.Watts(30, 0).command(oplus) }
        assertThrows(IllegalStateException::class.java) { ModuleAction.Current(500).command(oplus) }
    }

    @Test fun conflictCanOnlyDiscardSnapshot() {
        val conflict = qti.copy(conflict = true)
        assertEquals("forget", ModuleAction.Forget.command(conflict))
        assertThrows(IllegalStateException::class.java) { ModuleAction.Restore.command(conflict) }
        assertThrows(IllegalStateException::class.java) { ModuleAction.Current(1000).command(conflict) }
        assertThrows(IllegalStateException::class.java) { ModuleAction.Forget.command(qti) }
    }

    @Test fun verifiedMcaLimitsRoundDownAndProtectExistingLimits() {
        val state = read("driver=mca\nfamily=k90\nmca_level=0\nmin_ma=500\nmax_ma=13500\nmin_w=2\nmax_w=54\n" +
            "mca_steps=13500,11000,9000,8000,7000,6000,5000,4000,3500,3000,2500,2000,1500,1000,500\nuv=4000000")
        assertTrue(state.canSet)
        assertEquals(5 to 7000, state.mcaPreview(30, false))
        assertEquals(9 to 3500, state.mcaPreview(3900, true))
        assertEquals("current 13500", ModuleAction.Current(13500).command(state))
        assertEquals("watts 54", ModuleAction.Watts(54).command(state))
        assertThrows(IllegalArgumentException::class.java) { ModuleAction.Watts(1).command(state) }
        assertThrows(IllegalArgumentException::class.java) { ModuleAction.Current(499).command(state) }
        assertFalse(read("driver=mca\nmax_ma=13500").canSet)
        assertNull(state.copy(voltageUv = null).mcaPreview(10, false))
    }

    @Test fun optionalMcaReadingsNeverEnableDirectControl() {
        val state = read("driver=none\nfamily=k90ultra\nmca_ma=12500\nmca_level=3\nthermal=off\ntemp=312\ncpus=3")
        assertEquals("k90ultra", state.family)
        assertEquals(12500, state.mcaMa)
        assertEquals(3, state.mcaLevel)
        assertFalse(state.canSet)
        assertTrue(state.canHeat)
        assertNull(read("driver=none\nfamily=k90").mcaMa)
        assertNull(read("driver=none\nfamily=k100").family)
        assertNull(read("driver=none").family)
    }

    @Test fun cpuOnlyThermalRequiresValidSensorAndClusters() {
        val module = read("driver=none\nthermal=cool\nworker=1\ntemp=374\ncpus=3\nstage=warm")
        assertFalse(module.canSet)
        assertEquals(37.4f, module.temperature)
        assertTrue(module.worker)
        assertEquals("warm", module.stage)
        assertEquals(Thresholds(37, 41, 70, 45), module.thresholds)
        val custom = ModuleAction.Thermal(HeatMode.CUSTOM, Thresholds(38, 43, 80, 60))
        assertEquals("thermal custom 38 43 80 60", custom.command(module))
        assertTrue(HeatMode.EXTREME.legacy)
        assertThrows(IllegalStateException::class.java) { ModuleAction.Thermal(HeatMode.EXTREME).command(module) }
        assertFalse(module.copy(cpus = 0).canHeat)
        val noSensor = module.copy(temperature = null)
        assertThrows(IllegalStateException::class.java) { custom.command(noSensor) }
        assertEquals("thermal off", ModuleAction.Thermal(HeatMode.OFF).command(noSensor))
    }

    @Test fun corruptProfileAllowsOnlyExplicitThermalReset() {
        val backup = requireNotNull(parse("ct=1\nok=0\nerror=backup", 1))
        val off = ModuleAction.Thermal(HeatMode.OFF)
        assertEquals("thermal off", off.command(backup))
        assertThrows(IllegalStateException::class.java) { ModuleAction.Thermal(HeatMode.PRO).command(backup) }
        assertThrows(IllegalStateException::class.java) { ModuleAction.Current(500).command(backup) }
        assertThrows(IllegalStateException::class.java) { off.command(ModuleStatus("disabled")) }
        assertThrows(IllegalStateException::class.java) { off.command(ModuleStatus("busy")) }
    }

    @Test fun partialRestoreAndStoppedWorkerAreNotTreatedAsSuccess() {
        val off = read("driver=none\nthermal=off\nworker=0\ntherm_error=none")
        assertFalse(off.workerStopped)
        assertFalse(off.restorePending)
        assertNull(off.thermalIssue)
        for (failure in listOf("cpu", "charge", "conflict")) {
            val partial = off.copy(thermError = failure)
            assertTrue(partial.restorePending)
            assertNotNull(partial.thermalIssue)
            assertEquals("thermal off", ModuleAction.Thermal(HeatMode.OFF).command(partial))
        }
        val stopped = off.copy(thermal = HeatMode.PRO)
        assertTrue(stopped.workerStopped)
        assertFalse(stopped.copy(worker = true).workerStopped)
    }

    @Test fun activeEclipseBlocksOnlyCustomThermalControl() {
        val custom = ModuleAction.Thermal(HeatMode.CUSTOM, Thresholds(50, 52, 80, 50))
        val off = ModuleAction.Thermal(HeatMode.OFF)
        for (mode in listOf("cool", "pro", "extreme", "danger", "unknown", "unexpected")) {
            val live = read("driver=qti\nmax_ma=1500\ntemp=360\nthermal=custom\nworker=0\neclipse=$mode\npaused=1")
            assertTrue(live.eclipseActive)
            assertTrue(live.hasEclipseGuard)
            assertTrue(live.paused)
            assertFalse(live.canHeat)
            assertFalse(live.workerStopped)
            assertTrue(live.canSet)
            assertEquals("current 1500", ModuleAction.Current(1500).command(live))
            assertEquals("thermal off", off.command(live))
            assertThrows(IllegalStateException::class.java) { custom.command(live) }
            assertThrows(IllegalStateException::class.java) { custom.command(live.copy(paused = false)) }
        }
        val conflict = parse("ct=1\nok=0\nerror=eclipse", 1)!!
        assertEquals(ECLIPSE_CONFLICT, conflict.message)
        assertEquals("thermal off", off.command(conflict))
        for (mode in listOf("none", "official")) {
            val live = read("driver=none\nthermal=off\ncpus=3\ntemp=355\neclipse=$mode\npaused=0")
            assertFalse(live.eclipseActive)
            assertEquals("thermal custom 50 52 80 50", custom.command(live))
        }
    }

    @Test fun legacyProfilesAreReadOnlyAndCannotOverlapEclipse() {
        for (mode in listOf("cool", "pro", "extreme")) {
            val old = read("driver=none\nthermal=$mode\ncpus=2\ntemp=331")
            assertFalse(old.hasEclipseGuard)
            assertEquals("none", old.eclipse)
            assertFalse(old.paused)
            assertFalse(old.allowsEclipse("pro"))
            assertTrue(old.allowsEclipse("official"))
            assertTrue(old.copy(hasEclipseGuard = true).allowsEclipse("pro"))
            assertTrue(old.copy(thermal = HeatMode.OFF).allowsEclipse("pro"))
            val oldMode = requireNotNull(old.thermal)
            assertTrue(oldMode.legacy)
            assertNotNull(old.thresholds)
            assertThrows(IllegalStateException::class.java) { ModuleAction.Thermal(oldMode).command(old) }
        }
    }

    @Test fun customRangesAndSpacing() {
        val module = read("driver=none\nthermal=off\ncpus=3\ntemp=350")
        val t = Thresholds(50, 52, 95, 95)
        assertTrue(t.valid)
        assertTrue(Thresholds(33, 35, 50, 35).valid)
        assertTrue(Thresholds(44, 50, 80, 60).valid)
        for (invalid in listOf(t.copy(warm=51), t.copy(hot=51), t.copy(hot=53), t.copy(warmCpu=96),
            t.copy(hotCpu=34), t.copy(warmCpu=90))) {
            assertThrows(IllegalArgumentException::class.java) {
                ModuleAction.Thermal(HeatMode.CUSTOM, invalid).command(module)
            }
        }
    }

    private val dynamic = read("driver=mca\nfamily=none\nstatus=Charging\ninstant=1\nqueue=idle\n" +
        "uv=4000000\nmin_ma=500\nmax_ma=10500\nmin_w=2\nmax_w=42\n" +
        "mca_level=2\nmca_steps=13000,10500,8500,7200,7200,6000,4500,2000,500")

    @Test fun genericStepsAndInstantRequestFollowTheLiveTable() {
        val action = ModuleAction.Watts(30)
        assertTrue(dynamic.canInstant)
        assertEquals(4 to 7200, dynamic.mcaPreview(30, false))
        assertEquals("now mca watts 30", action.instantCommand(dynamic))
        val unplugged = dynamic.copy(chargeStatus = "Discharging")
        assertFalse(action.sameRequest(dynamic, unplugged))
        assertTrue(runCatching { action.instantCommand(unplugged) }.isFailure)
        assertEquals("queue watts 30", action.command(unplugged))
        assertFalse(action.sameRequest(dynamic, dynamic.copy(mcaSteps = dynamic.mcaSteps.drop(1))))
        val reply = dynamic.copy(manual = true, enabled = true, saved = true,
            mcaLevel = 4, ma = 7200, baseMa = 7200, baseW = 30)
        assertTrue(action.matchesPower(reply))
        assertTrue(ModuleAction.Current(7500).matchesPower(reply))
        assertFalse(action.matchesPower(reply.copy(baseW = 15)))
        assertFalse(action.matchesPower(reply.copy(ma = 8500)))
    }

    @Test fun invalidRowsOrOutOfBoundsIndexNeverProduceMcaCommands() {
        for (rows in listOf("", "8000", "8000,9000,500", "8000,xyz,500", "8000,8000", "8000,0,500")) {
            val s = read("driver=mca\nmca_level=1\nmin_ma=500\nmax_ma=8000\nmca_steps=$rows")
            assertTrue(s.mcaSteps.isEmpty())
            assertFalse(s.canSet)
        }
        assertFalse(dynamic.copy(mcaLevel = 10).canInstant)
        assertFalse(dynamic.copy(maxMa = 13001).canInstant)
    }

    @Test fun realTimeRequiresAnAvailableDriverAndTwoQuickReadings() {
        val unavailable = read("driver=none\ninstant=1\nstatus=Charging\nmca_reason=flat\nmca_count=15\nsic_reason=thermal")
        assertFalse(unavailable.canInstant)
        assertEquals(15, unavailable.mcaCount)
        val v = read("driver=vote\ninstant=1\nstatus=Charging\nmax_w=70\nmin_w=2\nmin_ma=500\nmax_ma=20000\n" +
            "uv=4000000\nmca_reason=flat\nmca_count=15\nvote_reason=ready\nvote_state=masked\n" +
            "vote_single=10500\nvote_multi=12600\nma=10500\nbase_ma=17500\nbase_w=70\nsaved=1\nmanual=1\nenabled=1")
        val action = ModuleAction.Watts(70)
        assertEquals("now vote watts 70", action.instantCommand(v))
        assertTrue(action.matchesPower(v))
        assertFalse(action.matchesPower(v.copy(voteMulti = 19000)))
        assertFalse(action.matchesPower(v.copy(voteState = "changed")))
        assertFalse(v.copy(voteSingle = null).canSet)
        assertFalse(v.copy(maxW = 71).canSet)
        assertFalse(v.copy(voteReason = "format").canSet)
    }

    @Test fun sicCanLimitCurrentWithoutInventingAnyLevels() {
        val s = read("driver=sic\nstatus=Charging\ninstant=1\nqueue=idle\nmin_ma=500\nmax_ma=10500\n" +
            "min_w=2\nmax_w=42\nma=10500\nmca_level=2\nmca_reason=missing")
        assertTrue(s.canInstant)
        assertNull(s.mcaPreview(30, false))
        val action = ModuleAction.Current(7500)
        assertEquals("now sic current 7500", action.instantCommand(s))
        assertTrue(runCatching { ModuleAction.Current(10501).instantCommand(s) }.isFailure)
        assertTrue(runCatching { ModuleAction.Watts(43).instantCommand(s) }.isFailure)
        val reply = s.copy(manual = true, enabled = true, saved = true, ma = 7500, baseMa = 7500)
        assertTrue(action.matchesPower(reply))
        assertFalse(action.matchesPower(reply.copy(baseMa = 8000)))
        assertFalse(action.matchesPower(reply.copy(conflict = true)))
    }

    @Test fun seventyWattCeilingShowsTheDriverLimitAndKeepsOldModulesCompatible() {
        val s = dynamic.copy(maxW = 70)
        val w = ModuleAction.Watts(70)
        assertEquals("now mca watts 70", w.instantCommand(s))
        assertEquals("queue watts 70", w.command(s.copy(chargeStatus = "Discharging")))
        assertEquals(2 to 10500, s.mcaPreview(70, false))
        assertEquals("≈ 42 W", s.estimateLimit(s.previewWattsMa(70)))
        assertEquals("≈ 28.8 W", s.estimateLimit(s.previewWattsMa(30)))
        assertTrue(runCatching { ModuleAction.Watts(71).command(s) }.isFailure)
        assertTrue(runCatching { w.command(dynamic) }.isFailure)
        val reply = s.copy(manual = true, enabled = true, saved = true, baseW = 70, baseMa = 10500, ma = 10500)
        assertTrue(w.matchesPower(reply))
        assertFalse(w.matchesPower(reply.copy(baseMa = 17500)))
    }

    @Test fun directCeilingAcceptsSeventyOnlyWithinTheInitialCurrent() {
        val s = dynamic.copy(driver = ChargeDriver.SIC, maxW = 70, mcaSteps = emptyList())
        assertEquals("now sic watts 70", ModuleAction.Watts(70).instantCommand(s))
        assertEquals(10500, s.previewWattsMa(70))
        val high = s.copy(maxMa = 20000)
        assertEquals(17500, high.previewWattsMa(70))
        assertEquals("≈ 70 W", high.estimateLimit(high.previewWattsMa(70)))
        assertEquals(16904, high.copy(voltageUv = 4140999).previewWattsMa(70))
        assertNull(s.copy(voltageUv = null).previewWattsMa(70))
    }
}
