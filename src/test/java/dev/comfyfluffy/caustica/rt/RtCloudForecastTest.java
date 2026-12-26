package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RtCloudForecastTest {
    private final Object world = new Object();
    private final RtCloudForecast forecast = new RtCloudForecast();

    private RtCloudForecast.State at(long tick, float rain) {
        return forecast.update(world,tick,0,1,rain,0,false,120,0,false);
    }

    @Test void rainClearsInGameTimeWithABoundedOpportunityForShafts() {
        assertEquals(0,at(100,0).opening());
        assertEquals(0,at(101,1).opening());
        assertEquals(0,at(300,1).opening());
        assertEquals(1,at(300,0).rainOffset());
        var middle = at(1500,0);
        assertEquals(.5f,middle.rainOffset(),1e-5f);
        assertTrue(middle.opening() > .5f);
        assertEquals(middle.rainOffset(),at(1480,0).rainOffset());
        assertEquals(middle,at(1500,0));
        assertEquals(0,at(2700,0).rainOffset());
        assertEquals(0,at(2700,0).opening());
        at(2800,1);
        assertEquals(0,at(3000,1).opening());
        assertEquals(0,forecast.update(new Object(),3010,0,1,0,0,true,120,0,false).rainOffset());
    }

    @Test void zeroCloudsAndInstantClearingCannotEnableSpecialBeams() {
        at(0,1);
        assertEquals(0,forecast.update(world,1200,0,0,0,0,true,120,0,false).opening());
        at(1500,1);
        var instant = forecast.update(world,1501,0,1,0,0,false,0,0,false);
        assertEquals(0,instant.opening());
        assertEquals(0,instant.rainOffset());
    }

    @Test void noSpecialShaftsDuringRainOnsetOrAfterADrizzle() {
        for (int i=0;i<=30;i++) assertEquals(0,at(i,i*.01f).opening());
        assertEquals(0,at(100,0).opening());
        for (int i=0;i<=100;i++) {
            var state = forecast.update(world,200+i,0,1,i*.01f,0,false,0,0,false);
            assertEquals(0,state.opening());
        }
    }

    @Test void bothWeatherStatesVaryContinuouslyAndKeepManualZero() {
        for (int rain = 0; rain <= 1; rain++) {
            forecast.clear();
            float min=2, max=0, prev=0;
            for (int i=0;i<=12000;i++) {
                var state = forecast.update(world,i,0,1,rain,0,true,120,0,false);
                if (i>0) assertTrue(Math.abs(state.coverage()-prev)<.003);
                assertEquals(0,state.opening());
                prev=state.coverage();
                min=Math.min(min,prev); max=Math.max(max,prev);
            }
            assertTrue(max-min>.45f);
            assertEquals(0,forecast.update(world,13000,0,0,rain,0,true,120,0,false).coverage());
        }
    }

    @Test void retainedMoistureFeedsAllDecksWithoutJumpingAtRainStop() {
        var storm = forecast.update(world,0,0,1,1,1,false,120,0,false);
        float previousRain = 1 + storm.rainOffset();
        float previousStorm = 1 + storm.thunderOffset();
        for (int i = 0; i <= 2400; i++) {
            var state = forecast.update(world,i,0,1,0,0,false,120,0,false);
            assertTrue(state.rainOffset() <= previousRain && previousRain - state.rainOffset() < .001);
            assertTrue(state.thunderOffset() <= previousStorm && previousStorm - state.thunderOffset() < .002);
            assertEquals(0f, state.flash());
            if (i == 1200) {
                assertEquals(.5f, state.rainOffset(), 1e-5f);
                assertEquals(0f, state.thunderOffset());
            }
            previousRain = state.rainOffset();
            previousStorm = state.thunderOffset();
        }
        assertEquals(0f, previousRain);
        assertEquals(0f, previousStorm);
    }

    @Test void lightningNeedsThunderAndHonorsVanillaAccessibility() {
        int lit=0;
        for (int i=0;i<960;i++) {
            float f=forecast.update(world,i,0,1,1,1,false,120,0,false).flash();
            assertTrue(f>=0 && f<=1);
            if (f>0) lit++;
            assertEquals(0,forecast.update(world,i,0,1,1,1,false,120,1,true).flash());
        }
        assertTrue(lit>0 && lit<=39);
        assertEquals(1,forecast.update(world,960,0,1,1,1,false,120,1,false).flash());
        assertEquals(0,forecast.update(world,961,0,1,0,0,false,120,1,false).flash());
    }
}
