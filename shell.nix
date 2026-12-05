# Run:  nix-shell --run ./spell-buddy
{ pkgs ? import <nixpkgs> {} }:
pkgs.mkShell {
  packages = [
    (pkgs.python3.withPackages (ps: [ ps.pygobject3 ps.pyenchant ]))
    pkgs.gtk3
    pkgs.gobject-introspection
    pkgs.enchant
    pkgs.hunspellDicts.en_US
    pkgs.hunspellDicts.en_GB-ise
    pkgs.espeak-ng
  ];
  shellHook = ''
    export DICPATH=${pkgs.hunspellDicts.en_US}/share/hunspell:${pkgs.hunspellDicts.en_GB-ise}/share/hunspell
  '';
}
