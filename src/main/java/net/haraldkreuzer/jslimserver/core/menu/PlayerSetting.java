package net.haraldkreuzer.jslimserver.core.menu;

/**
 * A setting of a player that a menu shows and changes (Perl: the INPUT.Choice and INPUT.Bar leaves of
 * Slim::Buttons::Settings, the settings items of Slim::Control::Jive). What it offers and what a change does is in
 * {@link net.haraldkreuzer.jslimserver.core.menu.settings.PlayerSettingsMenu}.
 */
public enum PlayerSetting {
    REPEAT("REPEAT"),
    SHUFFLE("SHUFFLE"),
    VOLUME("VOLUME"),
    /** the volume fixed at 100 % — the digital volume control off (Perl: Jive fixedVolumeSettingsQuery) */
    FIXED_VOLUME("FIXED_VOLUME"),
    BASS("BASS"),
    TREBLE("TREBLE"),
    PITCH("PITCH"),
    STEREO_XL("STEREOXL"),
    ANALOG_OUT("SETUP_ANALOGOUTMODE"),
    /** the gain of the line in (Boom) */
    LINE_IN_LEVEL("LINE_IN_LEVEL"),
    /** the line in plays whenever something is plugged in, not only when chosen (Boom) */
    LINE_IN_ALWAYS_ON("LINE_IN_ALWAYS_ON"),
    TRANSITION("SETUP_TRANSITIONTYPE"),
    REPLAY_GAIN("REPLAYGAIN"),
    TITLE_FORMAT("TITLEFORMAT"),
    TEXT_SIZE("TEXTSIZE"),
    /** the text size while the player is off (Perl: Jive playerTextMenu idleFont) */
    TEXT_SIZE_OFF("OFFDISPLAYSIZE"),
    BRIGHTNESS_POWER_ON("SETUP_POWERONBRIGHTNESS"),
    BRIGHTNESS_POWER_OFF("SETUP_POWEROFFBRIGHTNESS"),
    BRIGHTNESS_IDLE("SETUP_IDLEBRIGHTNESS"),
    MIN_AUTO_BRIGHTNESS("SETUP_MINAUTOBRIGHTNESS"),
    AUTO_BRIGHTNESS_SENSITIVITY("SETUP_SENSAUTOBRIGHTNESS"),
    SAVER_PLAYING("SETUP_SCREENSAVER"),
    SAVER_STOPPED("SETUP_IDLESAVER"),
    SAVER_OFF("SETUP_OFFSAVER"),
    SAVER_ALARM("SETUP_ALARMSAVER"),
    PLAYING_DISPLAY("SETUP_PLAYINGDISPLAYMODE"),
    VISUALIZER("SETUP_VISUALIZERMODE"),
    SHOW_COUNT("SETUP_SHOWCOUNT");

    private final String token;

    PlayerSetting(String token) {
        this.token = token;
    }

    /** Its name, a string token (Perl: the key of the setting in %menuParams) */
    public MenuText title() {
        return MenuText.token(token);
    }
}
