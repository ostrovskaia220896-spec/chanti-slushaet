package ru.chanti.slushaet;

/** Immutable counters. Repeated snapshots replace, rather than add to, the current run. */
final class ProcessingTotals {
    final int runs,parts,maxTemp;
    final long audio,compute,elapsed,cooling;
    ProcessingTotals(int runs,int parts,long audio,long compute,long elapsed,long cooling,int maxTemp){
        this.runs=Math.max(0,runs);this.parts=Math.max(0,parts);
        this.audio=Math.max(0,audio);this.compute=Math.max(0,compute);
        this.elapsed=Math.max(0,elapsed);this.cooling=Math.max(0,cooling);
        this.maxTemp=maxTemp;
    }
    static ProcessingTotals empty(){return new ProcessingTotals(0,0,0,0,0,0,-1);}
    ProcessingTotals plus(ProcessingTotals b){
        return new ProcessingTotals(runs+b.runs,parts+b.parts,audio+b.audio,compute+b.compute,
            elapsed+b.elapsed,cooling+b.cooling,Math.max(maxTemp,b.maxTemp));
    }
}
