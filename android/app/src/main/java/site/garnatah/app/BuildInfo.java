package site.garnatah.app;

/** Version comes from app/build.gradle (build.ps1 -Bump raises it). */
public final class BuildInfo {
    public static final String VERSION = BuildConfig.VERSION_NAME;
    public static final int CODE = BuildConfig.VERSION_CODE;
    private BuildInfo() {}
}
