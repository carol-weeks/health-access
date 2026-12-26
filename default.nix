# Build and install:  nix-env -f . -i    (or: nix-build)
{ pkgs ? import <nixpkgs> { } }:

let
  python = pkgs.python3.withPackages (ps: [ ps.pygobject3 ps.pyenchant ]);
  dicts = "${pkgs.hunspellDicts.en_US}/share/hunspell:${pkgs.hunspellDicts.en_GB-ise}/share/hunspell";
in
pkgs.stdenv.mkDerivation {
  pname = "health-access";
  version = "1.0.0";
  src = pkgs.lib.cleanSource ./.;

  nativeBuildInputs = [
    (pkgs.wrapGAppsHook3 or pkgs.wrapGAppsHook)
    pkgs.gobject-introspection
  ];
  buildInputs = [ pkgs.gtk3 pkgs.at-spi2-core pkgs.gsettings-desktop-schemas ];

  dontBuild = true;
  dontWrapGApps = true;

  # The program's own files stay in its own folder, so that it never clashes
  # with another app that also has an app_voices.py.
  installPhase = ''
    runHook preInstall
    install -Dm644 health_access.py $out/share/health-access/health_access.py
    install -Dm644 app_voices.py $out/share/health-access/app_voices.py
    install -Dm644 LICENSE $out/share/doc/health-access/LICENSE
    install -Dm644 health-access.desktop $out/share/applications/health-access.desktop
    sed -i 's|^Exec=.*|Exec=health-access|' $out/share/applications/health-access.desktop
    runHook postInstall
  '';

  preFixup = ''
    makeWrapper ${python}/bin/python3 $out/bin/health-access \
      "''${gappsWrapperArgs[@]}" \
      --add-flags $out/share/health-access/health_access.py \
      --prefix DICPATH : "${dicts}" \
      --prefix PATH : ${pkgs.lib.makeBinPath [ pkgs.espeak-ng ]}
  '';

  doInstallCheck = true;
  installCheckPhase = ''
    HOME=$TMPDIR $out/bin/health-access --self-test
  '';

  meta = {
    description = "Accessible health journal with speech";
    license = pkgs.lib.licenses.agpl3Plus;
    mainProgram = "health-access";
  };
}
