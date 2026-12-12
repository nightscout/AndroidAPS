{
  pkgs ? import <nixpkgs> { },
  ...
}:
with pkgs;
mkShellNoCC {
  name = "AndroidAPS-dev-shell";

  buildInputs = [
    jdk # nixpkgs alias to the latest OpenJDK LTS
    android-tools
    sdkmanager
    apksigner
  ];

  shellHook = ''
    export ANDROID_HOME="$HOME/.local/share/android-home/"
    mkdir -p $ANDROID_HOME
  '';
}
