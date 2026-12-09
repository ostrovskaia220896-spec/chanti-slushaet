package ru.chanti.slushaet;
import org.junit.Test;
import static org.junit.Assert.*;
public class MagirAutoVoicesTest {
    @Test public void onlyStartWhenAllPrerequisitesMet(){
        assertTrue(MagirAutoVoices.eligible(true,true,true,true,false,false));
        assertFalse(MagirAutoVoices.eligible(false,true,true,true,false,false));
        assertFalse(MagirAutoVoices.eligible(true,false,true,true,false,false));
        assertFalse(MagirAutoVoices.eligible(true,true,false,true,false,false));
        assertFalse(MagirAutoVoices.eligible(true,true,true,false,false,false));
        assertFalse(MagirAutoVoices.eligible(true,true,true,true,true,false));
        assertFalse(MagirAutoVoices.eligible(true,true,true,true,false,true));
    }
}
