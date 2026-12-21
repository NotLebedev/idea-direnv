{
  description = "Java 21 and Gradle development environment";

  inputs = {
    nixpkgs.url = "github:nixos/nixpkgs/nixos-unstable";
  };

  outputs = { self, nixpkgs }:
    let
      system = "x86_64-linux";

      javaVersion = 21;
      overlays = [
        # Use same java version for build tools
        (final: prev: rec {
          jdk = prev."jdk${toString javaVersion}";
          jdk_headless = prev."jdk${toString javaVersion}_headless";
          gradle_9 = prev.gradle_9.override { java = jdk; };
        })
      ];

      pkgs = import nixpkgs {
        inherit system overlays;
      };

      # By default pkgs.gradle has layout different from
      # normal gradle installation and needs to be shuffled
      # around to be usable by idea with GRADLE_HOME env
      gradle_home = pkgs.stdenv.mkDerivation {
        name = "gradle_home";
        phases = [ "installPhase" ];
        installPhase = ''
          mkdir -p $out
          ln -s ${pkgs.gradle_9}/bin $out
          ln -s ${pkgs.gradle_9}/libexec/gradle/lib $out
        '';
      };

    in
    {
      devShells.${system}.default = pkgs.mkShell {
        GRADLE = "${pkgs.gradle_9}/bin/gradle";
        GRADLE_HOME = "${gradle_home}";
        JAVA_HOME = "${pkgs.jdk}/lib/openjdk";


        buildInputs = with pkgs; [
          jdk
          gradle_9
        ];
      };
    };
}
