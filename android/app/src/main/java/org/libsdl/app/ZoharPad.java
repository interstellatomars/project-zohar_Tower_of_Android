package org.libsdl.app;

/** The gamepad on the screen, for SDL one gamepad more. In SDL's package, as the calls it needs are not public. */
public final class ZoharPad {
    /** No id that the system gives an input device. */
    private static final int DEVICE = 0x5A0A;
    /** The buttons from A to the four directions, in the order of SDL's gamepad buttons (0 to 14). */
    private static final int BUTTONS = 0x7FFF;
    /** Both sticks and both triggers. */
    private static final int AXES = 0x3F;

    private ZoharPad() {
    }

    public static void add() {
        SDLControllerManager.nativeAddJoystick(DEVICE, "Touch gamepad", "zohar-touch", 0, 0, BUTTONS, 6, AXES, 0, false,
                                               false);
    }

    public static void remove() {
        SDLControllerManager.nativeRemoveJoystick(DEVICE);
    }

    public static void button(int keycode, boolean down) {
        if (down)
            SDLControllerManager.onNativePadDown(DEVICE, keycode);
        else
            SDLControllerManager.onNativePadUp(DEVICE, keycode);
    }

    /** Axes 0 to 3 are the sticks (-1 to 1), 4 and 5 the triggers (-1 at rest, 1 pressed). */
    public static void axis(int axis, float value) {
        SDLControllerManager.onNativeJoy(DEVICE, axis, value);
    }
}
