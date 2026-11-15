package dev.comfyfluffy.caustica;
/** Only logger isolation. All provider/policy/native holder code is compiled from real sources/JAR. */
public final class CausticaMod {
    public static final TestLogger LOGGER=new TestLogger();
    public static final class TestLogger {
        public String lastInfo;
        public void info(String message,Object... args){for(var arg:args)message=message.replaceFirst("\\{\\}",java.util.regex.Matcher.quoteReplacement(String.valueOf(arg)));lastInfo=message;}
        public void warn(String message,Object... args){}
    }
}
