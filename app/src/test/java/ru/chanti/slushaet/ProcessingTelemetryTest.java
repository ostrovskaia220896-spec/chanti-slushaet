package ru.chanti.slushaet;
import org.junit.Test;
import static org.junit.Assert.*;
public class ProcessingTelemetryTest {
    @Test public void conservativeBatteryThreshold(){
        assertFalse(ProcessingTelemetry.hot(419,0));
        assertTrue(ProcessingTelemetry.hot(420,0));
        assertFalse(ProcessingTelemetry.cooled(400,0));
        assertTrue(ProcessingTelemetry.cooled(390,0));
    }
    @Test public void systemHeatEvenWithoutBatterySensor(){
        assertTrue(ProcessingTelemetry.hot(-1,3));
        assertFalse(ProcessingTelemetry.cooled(370,3));
        assertTrue(ProcessingTelemetry.cooled(-1,0));
    }
}
