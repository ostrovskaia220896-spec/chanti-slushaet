package ru.chanti.slushaet;
import org.junit.Test;
import static org.junit.Assert.*;
public class ProcessingTotalsTest {
    @Test public void totalsAcrossRestartsWithoutRepeatedSnapshotDoubleCounting(){
        ProcessingTotals old=new ProcessingTotals(1,43,12900000,18000000,21600000,3600000,420);
        ProcessingTotals live=old.plus(new ProcessingTotals(1,5,1500000,2200000,2200000,0,382));
        ProcessingTotals end=old.plus(new ProcessingTotals(1,10,2889000,4506000,4510000,0,387));
        assertEquals(48,live.parts);assertEquals(53,end.parts);assertEquals(2,end.runs);
        assertEquals(15789000,end.audio);assertEquals(26110000,end.elapsed);
        assertEquals(3600000,end.cooling);assertEquals(420,end.maxTemp);
        assertEquals(0,ProcessingTotals.empty().parts);
    }
    @Test public void recoveryIsBoundedAndRespectsStop(){
        assertTrue(MagirRecovery.eligible(false,false,false));
        assertFalse(MagirRecovery.eligible(true,false,false));
        assertFalse(MagirRecovery.eligible(false,true,false));
        assertFalse(MagirRecovery.eligible(false,false,true));
    }
}
