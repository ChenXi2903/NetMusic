package chenxi.netmusic.app;

/**
 * Chooses the playback backend for one track.
 *
 * <p>The lean build only ever has the platform player, so both hooks are constants. The full build
 * drops in its own copy of this class (same package) that can hand out a software decoder.
 */
final class Engines {

    private Engines() {
    }

    /** True when this build ships a decoder that can play what the platform player cannot. */
    static boolean softAvailable() {
        return false;
    }

    /** Fresh engine for one track; the caller owns it and must release it. */
    static AudioEngine create(boolean soft) {
        return new SystemEngine();
    }
}