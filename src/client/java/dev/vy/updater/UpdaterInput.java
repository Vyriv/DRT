package dev.vy.updater;

import java.util.HashSet;
import java.util.Set;

/** Per-screen capture lasts through the release of the button or key that dismissed the modal. */
public final class UpdaterInput {
    private final Set<Integer> buttons=new HashSet<>();
    private final Set<Integer> keys=new HashSet<>();

    public static int parentCoordinate(boolean modal,int value) {
        return modal ? -10_000 : value;
    }

    public void pressButton(int button,boolean modal) {
        if(modal)buttons.add(button);
        else buttons.remove(button);
    }

    public boolean drag(int button,boolean modal) {
        return modal || buttons.contains(button);
    }

    public boolean releaseButton(int button,boolean modal) {
        return buttons.remove(button) || modal;
    }

    public boolean repeatedKey(int key,boolean modal) {
        if(modal)keys.add(key);
        return !modal && keys.contains(key);
    }

    public boolean releaseKey(int key,boolean modal) {
        return keys.remove(key) || modal;
    }
}
