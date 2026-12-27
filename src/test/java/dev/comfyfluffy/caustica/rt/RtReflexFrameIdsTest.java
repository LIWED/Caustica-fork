package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RtReflexFrameIdsTest {
    @Test
    void normalFrameUsesOneApplicationIdAcrossSimulationAndRendering() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        assertEquals(1, ids.nextSleepValue());
        long simulation = ids.beginSimulation();
        assertEquals(simulation, ids.pendingSimulationId());
        long scope = ids.enterRenderScope();
        assertEquals(0, ids.currentRenderId());
        assertEquals(simulation, ids.bindRender());
        assertEquals(0, ids.pendingSimulationId());
        assertTrue(ids.takeSimulationEnd());
        assertFalse(ids.takeSimulationEnd());
        assertEquals(simulation, ids.currentRenderId());
        assertEquals(1, ids.nextPresentId());
        ids.endRenderScope(scope);
        assertEquals(0, ids.currentRenderId());
    }

    @Test
    void standaloneRenderDoesNotDesynchronizeTheNextSimulatedFrame() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        assertEquals(1, ids.nextSleepValue());
        long first = ids.beginSimulation();
        long normal = ids.enterRenderScope();
        assertEquals(first, ids.bindRender());
        assertTrue(ids.takeSimulationEnd());
        assertEquals(1, ids.nextPresentId());
        ids.endRenderScope(normal);

        long forced = ids.enterRenderScope();
        long forcedId = ids.bindRender();
        assertTrue(forcedId > first);
        assertFalse(ids.takeSimulationEnd());
        assertEquals(2, ids.nextPresentId());
        ids.endRenderScope(forced);

        assertEquals(2, ids.nextSleepValue(), "Forced rendering must not perform another sleep");
        long nextSimulation = ids.beginSimulation();
        assertTrue(nextSimulation > forcedId);
        long next = ids.enterRenderScope();
        assertEquals(nextSimulation, ids.bindRender());
        assertTrue(ids.takeSimulationEnd());
        assertEquals(3, ids.nextPresentId());
        ids.endRenderScope(next);
    }

    @Test
    void forcedRenderInsideTickConsumesPendingSimulationOnlyOnce() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        long simulation = ids.beginSimulation();
        long forced = ids.enterRenderScope();
        assertEquals(simulation, ids.bindRender());
        assertTrue(ids.takeSimulationEnd());
        ids.endRenderScope(forced);
        long ordinary = ids.enterRenderScope();
        assertTrue(ids.bindRender() > simulation);
        assertFalse(ids.takeSimulationEnd());
        ids.endRenderScope(ordinary);
    }

    @Test
    void earlyReturnBeforeActualRenderingPreservesPendingSimulation() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        long simulation = ids.beginSimulation();
        long skipped = ids.enterRenderScope();
        assertEquals(0, ids.currentRenderId());
        assertFalse(ids.takeSimulationEnd());
        ids.endRenderScope(skipped);
        assertEquals(simulation, ids.pendingSimulationId());
        long actual = ids.enterRenderScope();
        assertEquals(simulation, ids.bindRender());
        assertTrue(ids.takeSimulationEnd());
        ids.endRenderScope(actual);
    }

    @Test
    void nextTickReplacesAnUnrenderedSimulationInsteadOfReusingItsId() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        long skippedSimulation = ids.beginSimulation();
        long skipped = ids.enterRenderScope();
        ids.endRenderScope(skipped);
        long nextSimulation = ids.beginSimulation();
        assertTrue(nextSimulation > skippedSimulation);
        long actual = ids.enterRenderScope();
        assertEquals(nextSimulation, ids.bindRender());
        assertTrue(ids.takeSimulationEnd());
        assertEquals(1, ids.nextPresentId(), "A skipped render must not consume a WSI sequence value");
        ids.endRenderScope(actual);
    }

    @Test
    void renderingWithoutPresentationDoesNotAdvanceThePresentSequence() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        long first = ids.enterRenderScope();
        long firstId = ids.bindRender();
        ids.endRenderScope(first);
        long second = ids.enterRenderScope();
        assertTrue(ids.bindRender() > firstId);
        assertEquals(1, ids.nextPresentId());
        ids.endRenderScope(second);
    }

    @Test
    void multiplePresentIdsDoNotAdvanceTheBoundApplicationFrame() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        long scope = ids.enterRenderScope();
        long application = ids.bindRender();
        for (int present = 1; present <= 4; present++) {
            assertEquals(present, ids.nextPresentId());
            assertEquals(application, ids.currentRenderId());
            assertEquals(application, ids.bindRender());
        }
        assertEquals(1, ids.nextSleepValue());
        ids.endRenderScope(scope);
    }

    @Test
    void nestedRenderingRestoresItsParentAndSimulationEndFlag() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        long simulation = ids.beginSimulation();
        long outer = ids.enterRenderScope();
        assertEquals(simulation, ids.bindRender());
        long inner = ids.enterRenderScope();
        assertEquals(0, ids.currentRenderId());
        assertFalse(ids.takeSimulationEnd());
        assertTrue(ids.bindRender() > simulation);
        assertFalse(ids.takeSimulationEnd());
        ids.endRenderScope(inner);
        assertEquals(simulation, ids.currentRenderId());
        assertTrue(ids.takeSimulationEnd());
        ids.endRenderScope(outer);
        assertEquals(0, ids.currentRenderId());
    }

    @Test
    void skippedNestedScopeDoesNotConsumeItsParentsPendingSimulation() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        long simulation = ids.beginSimulation();
        long outer = ids.enterRenderScope();
        long skippedInner = ids.enterRenderScope();
        ids.endRenderScope(skippedInner);
        assertEquals(simulation, ids.pendingSimulationId());
        assertEquals(simulation, ids.bindRender());
        assertTrue(ids.takeSimulationEnd());
        ids.endRenderScope(outer);
    }

    @Test
    void bindingIsIdempotentAndDoesNotRearmSimulationEnd() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        long simulation = ids.beginSimulation();
        long scope = ids.enterRenderScope();
        assertEquals(simulation, ids.bindRender());
        assertTrue(ids.takeSimulationEnd());
        assertEquals(simulation, ids.bindRender());
        assertEquals(simulation, ids.bindRender());
        assertFalse(ids.takeSimulationEnd());
        ids.endRenderScope(scope);
    }

    @Test
    void resizeBeforeBindingDiscardsOldSimulationButKeepsRenderScopeUsable() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        long oldSimulation = ids.beginSimulation();
        long scope = ids.enterRenderScope();
        ids.invalidateFrame();
        assertEquals(0, ids.pendingSimulationId());
        assertEquals(0, ids.currentRenderId());
        assertTrue(ids.bindRender() > oldSimulation);
        assertFalse(ids.takeSimulationEnd());
        assertEquals(1, ids.nextSleepValue());
        assertEquals(1, ids.nextPresentId());
        ids.endRenderScope(scope);
    }

    @Test
    void resizeAfterBindingAbortsTheOldFrameWithoutResettingSequences() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        assertEquals(1, ids.nextSleepValue());
        assertEquals(1, ids.nextPresentId());
        long simulation = ids.beginSimulation();
        long scope = ids.enterRenderScope();
        assertEquals(simulation, ids.bindRender());
        ids.invalidateFrame();
        assertEquals(0, ids.currentRenderId());
        assertEquals(0, ids.bindRender());
        assertFalse(ids.takeSimulationEnd());
        assertEquals(2, ids.nextSleepValue());
        assertEquals(2, ids.nextPresentId());
        ids.endRenderScope(scope);
        long next = ids.enterRenderScope();
        assertTrue(ids.bindRender() > simulation);
        ids.endRenderScope(next);
    }

    @Test
    void resizeInvalidatesBoundAncestorsButAllowsAnUnboundNestedFrame() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        long outer = ids.enterRenderScope();
        long firstId = ids.bindRender();
        long inner = ids.enterRenderScope();
        ids.invalidateFrame();
        assertTrue(ids.bindRender() > firstId);
        ids.endRenderScope(inner);
        assertEquals(0, ids.currentRenderId());
        assertEquals(0, ids.bindRender());
        ids.endRenderScope(outer);
    }

    @Test
    void bindingWithoutAScopeCannotConsumePendingSimulation() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        long simulation = ids.beginSimulation();
        assertEquals(0, ids.bindRender());
        assertEquals(0, ids.currentRenderId());
        assertFalse(ids.takeSimulationEnd());
        assertEquals(simulation, ids.pendingSimulationId());
    }

    @Test
    void deviceResetRestartsSequencesAndStaleFinallyCannotCloseANewFrame() {
        RtReflexFrameIds ids = new RtReflexFrameIds();
        ids.nextSleepValue();
        ids.nextPresentId();
        ids.beginSimulation();
        long oldScope = ids.enterRenderScope();
        ids.bindRender();
        ids.reset();
        assertEquals(0, ids.pendingSimulationId());
        assertEquals(0, ids.currentRenderId());
        assertEquals(1, ids.nextSleepValue());
        assertEquals(1, ids.nextPresentId());
        assertEquals(1, ids.beginSimulation());
        long newScope = ids.enterRenderScope();
        long newFrame = ids.bindRender();
        ids.endRenderScope(oldScope);
        assertEquals(newFrame, ids.currentRenderId());
        assertEquals(newFrame, ids.bindRender());
        ids.endRenderScope(newScope);
        ids.endRenderScope(oldScope);
        assertEquals(0, ids.currentRenderId());
    }
}
