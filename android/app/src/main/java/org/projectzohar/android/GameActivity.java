package org.projectzohar.android;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewGroup;

import org.libsdl.app.ZoharPad;

/** A game session, with a gamepad on the screen while no other is connected. */
public class GameActivity extends ZoharActivity implements InputManager.InputDeviceListener {
    private TouchPad pad;
    private boolean programStarted;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (mBrokenLibraries || mLayout == null)
            return;
        pad = new TouchPad(this);
        mLayout.addView(pad, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                        ViewGroup.LayoutParams.MATCH_PARENT));
        inputManager().registerInputDeviceListener(this, null);
        follow();
    }

    @Override
    protected void onDestroy() {
        inputManager().unregisterInputDeviceListener(this);
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        if (pad != null)
            pad.release();
        super.onPause();
    }

    @Override
    public void onProgramStarted() {
        runOnUiThread(() -> {
            programStarted = true;
            follow();
        });
    }

    @Override
    int firstPictureSeconds() {
        return 30;
    }

    private InputManager inputManager() {
        return (InputManager)getSystemService(Context.INPUT_SERVICE);
    }

    /** Shows or hides the pad. It leaves the program's list when hidden, so that a real gamepad is the first one. */
    private void follow() {
        boolean wanted = !gamepadConnected();
        pad.setVisibility(wanted ? TouchPad.VISIBLE : TouchPad.GONE);
        if (!programStarted)
            return;
        if (wanted) {
            ZoharPad.add();
            pad.start();
        } else {
            pad.release();
            ZoharPad.remove();
        }
    }

    private static boolean gamepadConnected() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            /* Fingerprint readers call themselves gamepads as well: a gamepad has a stick. */
            if (device != null && !device.isVirtual() && device.supportsSource(InputDevice.SOURCE_JOYSTICK)
                && device.supportsSource(InputDevice.SOURCE_GAMEPAD)
                && device.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_JOYSTICK) != null)
                return true;
        }
        return false;
    }

    @Override
    public void onInputDeviceAdded(int id) {
        follow();
    }

    @Override
    public void onInputDeviceRemoved(int id) {
        follow();
    }

    @Override
    public void onInputDeviceChanged(int id) {
        follow();
    }
}
