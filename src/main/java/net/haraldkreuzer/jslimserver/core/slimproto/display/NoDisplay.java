package net.haraldkreuzer.jslimserver.core.slimproto.display;

import lombok.Getter;
import lombok.Setter;


@Getter
@Setter
public class NoDisplay extends Display {


    public NoDisplay(DisplayContext context) {
        super(context);
    }

    /** Perl: NoDisplay.pm sub vfdmodel { 'none' } */
    @Override
    public String vfdmodel() { return "none"; }
}
