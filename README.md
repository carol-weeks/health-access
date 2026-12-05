# Health Access

An Android app for daily health goals, built to work with TalkBack.

- Today: progress on your daily goals for steps, water and heart rate checks, and a place to set them. A water goal can be suggested from your weight.
- Steps: counted with the phone's built-in step sensor.
- Heart rate: scanned with the back camera and flash through your fingertip, measured with a heart rate sensor if the device has one, or entered by hand.
- Water: log what you drink in ounces or milliliters. Phones cannot measure the water in your body, so the app tracks what you drink against your goal.

Readings are stored only on the device. This app is not a medical device.

## Build

Open this folder in Android Studio, or on NixOS:

    nix-shell --run "gradle assembleDebug"
    adb install -r app/build/outputs/apk/debug/app-debug.apk
