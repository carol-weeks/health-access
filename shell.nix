# Build environment for this app on NixOS: run `nix-shell`, then `gradle assembleDebug`.
{ pkgs ? import <nixpkgs> {
    config = { allowUnfree = true; android_sdk.accept_license = true; };
  } }:
let
  buildTools = "37.0.0";
  android = pkgs.androidenv.composeAndroidPackages {
    platformVersions = [ "37.2" ];
    buildToolsVersions = [ buildTools ];
    includeEmulator = false;
    includeSystemImages = false;
    includeNDK = false;
  };
  sdk = "${android.androidsdk}/libexec/android-sdk";
in
pkgs.mkShell {
  buildInputs = [ pkgs.jdk17 pkgs.gradle_9 ];
  ANDROID_HOME = sdk;
  ANDROID_SDK_ROOT = sdk;
  JAVA_HOME = pkgs.jdk17.home;
  # The aapt2 that Gradle downloads does not run on NixOS; use the SDK's patched one.
  GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdk}/build-tools/${buildTools}/aapt2";
}
