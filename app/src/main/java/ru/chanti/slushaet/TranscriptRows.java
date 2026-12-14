package ru.chanti.slushaet;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
final class TranscriptRows {
    private static final Pattern SOURCE=Pattern.compile("^(\\[[^\\]]+\\])\\s+(.*)$");
    static final class Label {
        final String speaker,reason;final boolean suspicious;
        Label(String speaker,String reason,boolean suspicious){this.speaker=speaker;this.reason=reason;this.suspicious=suspicious;}
    }
    private final Map<String,ArrayDeque<Label>> byRow=new HashMap<>();
    private static String key(String time,String content){
        return time+" "+content.trim().replaceAll("[\\r\\n]+"," ");
    }
    void add(String time,String content,Label label){
        byRow.computeIfAbsent(key(time,content),k->new ArrayDeque<>()).add(label);
    }
    Label take(String source){
        Matcher m=SOURCE.matcher(source.trim());
        if(m.matches()){
            ArrayDeque<Label> q=byRow.get(key(m.group(1),m.group(2)));
            if(q!=null&&!q.isEmpty())return q.removeFirst();
        }
        return new Label("Голос не определён","source_unmatched",false);
    }
    static String render(String source,Label label){
        Matcher m=SOURCE.matcher(source.trim());
        String prefix=label.suspicious?"ПРОВЕРИТЬ: возможное зацикливание Whisper; голос не назначен":label.speaker;
        if(m.matches())return m.group(1)+" ["+prefix+"] "+m.group(2);
        return "[время не определено] ["+prefix+"] "+source;
    }
}
