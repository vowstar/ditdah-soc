# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
{
  description = "DitDah-SoC: Zaozi + Syntheke RISC-V SoC integration for A3, A1, E1, and E2";

  inputs = {
    zaozi.url = "github:xinpian-tech/zaozi/6124c26ba317498b5e24c75a956611597a6d568a";
    nixpkgs.follows = "zaozi/nixpkgs";
    flake-utils.follows = "zaozi/flake-utils";
  };

  outputs = { self, flake-utils, zaozi, ... }:
    flake-utils.lib.eachDefaultSystem (system:
      let
        pkgs = zaozi.legacyPackages.${system}.extend (final: prev: {
          mkMavenRepository = args:
            let
              lock = builtins.fromJSON (builtins.readFile args.lockFile);
              metadata = final.lib.filterAttrs (_: artifact:
                builtins.hasAttr "maven-metadata.xml" artifact.files
              ) lock.artifacts;
              pinned = final.lib.mapAttrs (directory: _:
                let
                  prefix = "${directory}/";
                  coordinates = final.lib.filter (path:
                    final.lib.hasPrefix prefix path
                    && !(final.lib.hasInfix "/" (final.lib.removePrefix prefix path))
                  ) (builtins.attrNames lock.artifacts);
                  versions = builtins.sort final.lib.versionOlder
                    (map (final.lib.removePrefix prefix) coordinates);
                  parts = final.lib.splitString "/" directory;
                  artifactId = final.lib.last parts;
                  groupId = final.lib.concatStringsSep "." (final.lib.init parts);
                  latest = final.lib.last versions;
                  xml = final.writeText "pinned-maven-metadata.xml" ''
                    <?xml version="1.0" encoding="UTF-8"?>
                    <metadata>
                      <groupId>${groupId}</groupId><artifactId>${artifactId}</artifactId>
                      <versioning><latest>${latest}</latest><release>${latest}</release>
                        <versions>${final.lib.concatMapStrings (version: "<version>${version}</version>") versions}</versions>
                      </versioning>
                    </metadata>
                  '';
                in final.runCommand "pinned-maven-metadata-${artifactId}" { } ''
                  install -Dm444 ${xml} "$out/${directory}/maven-metadata.xml"
                  sha1sum "$out/${directory}/maven-metadata.xml" | cut -d' ' -f1 \
                    > "$out/${directory}/maven-metadata.xml.sha1"
                  chmod 444 "$out/${directory}/maven-metadata.xml.sha1"
                ''
              ) metadata;
            in prev.mkMavenRepository (pinned // args);
        });

        toolchain = import ./nix/toolchain.nix { inherit pkgs zaozi; };
        designs = import ./nix/designs.nix { inherit pkgs toolchain; };
      in
      {
        packages = designs.packages // {
          default = designs.packages.hetero-a1-e1-e2;
          zaozi-syntheke = toolchain.zaoziSyntheke;
        };

        apps = designs.apps // {
          default = {
            type = "app";
            program = "${toolchain.ditdahSocElaborate}/bin/ditdah-soc-elaborate";
          };
          elaborate = {
            type = "app";
            program = "${toolchain.ditdahSocElaborate}/bin/ditdah-soc-elaborate";
          };
        };

        devShells.default = pkgs.mkShell {
          buildInputs = [
            toolchain.ditdahSocScala
            toolchain.ditdahSocElaborate
            pkgs.scala-cli
            pkgs.jdk25
            pkgs.circt-install
            pkgs.mlir-install
            pkgs.verilator
            toolchain.yosysWithSlang
            toolchain.sbyWithSlang
            pkgs.bitwuzla
            pkgs.z3
            pkgs.dtc
            pkgs.reuse
            (pkgs.python313.withPackages (ps: [ ps.pytest ]))
          ];
          env = {
            YOSYS_SLANG_PLUGIN = "${toolchain.yosysSlang}/share/yosys/plugins/slang.so";
            DITDAH_JAVA = "${pkgs.jdk25}/bin/java";
            ZAOZI_JAR = toolchain.jar;
            ZAOZI_STDLIB_JAR = toolchain.stdlibJar;
            CIRCT_INSTALL_PATH = pkgs.circt-install;
            MLIR_INSTALL_PATH = pkgs.mlir-install;
            JAVA_TOOL_OPTIONS = "--enable-preview";
          };
        };
      }
    );
}
