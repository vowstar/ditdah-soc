# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
{ pkgs, zaozi }:
let
  zaoziSyntheke = pkgs.zaozi.zaozi-assembly.overrideAttrs (_: {
    name = "zaozi-syntheke";
    src = zaozi;
    buildPhase = ''
      mill --no-daemon --offline syntheke.zaoziBackend.assembly + stdlib.jar
    '';
    installPhase = ''
      mkdir -p $out/share/java
      add-determinism -j $NIX_BUILD_CORES out/syntheke/zaoziBackend/assembly.dest/out.jar out/stdlib/jar.dest/out.jar
      mv out/syntheke/zaoziBackend/assembly.dest/out.jar $out/share/java/elaborator.jar
      mv out/stdlib/jar.dest/out.jar $out/share/java/stdlib.jar
    '';
  });

  jar = "${zaoziSyntheke}/share/java/elaborator.jar";
  stdlibJar = "${zaoziSyntheke}/share/java/stdlib.jar";
  javaLibraryPath = "${pkgs.circt-install}/lib:${pkgs.mlir-install}/lib";

  scalaCompileArgs = pkgs.lib.escapeShellArgs [
    "--server=false"
    "--java-home" "${pkgs.jdk25}"
    "--extra-jars" jar
    "--extra-jars" stdlibJar
    "--scala-version" "3.8.4"
    "-O=-experimental"
  ];

  # Compiles unified Scala sources (soc/src + deps/ditdah-{a1,e1,e2}) with content-addressed cache.
  ditdahSocScala = pkgs.writeShellScriptBin "ditdah-soc-scala" ''
    set -euo pipefail
    repoRoot="''${DITDAH_SOC_ROOT:-$(pwd)}"
    mainClass="com.vowstar.ditdah.soc.DitDahSocMain"
    if [ "$#" -ge 2 ] && [ "$1" = "--main-class" ]; then
      mainClass="$2"
      shift 2
    fi
    if [ "$#" -ge 1 ] && [ "$1" = "--" ]; then
      shift
    fi

    collectSources() {
      local root="$1"
      local hasSocProtocols=0
      if [ -d "$root/soc/src/protocols" ] && ${pkgs.gnugrep}/bin/grep -rql "object Axi4Protocol" "$root/soc/src/protocols" 2>/dev/null; then
        hasSocProtocols=1
      fi
      if [ -d "$root/soc/src" ]; then
        ${pkgs.findutils}/bin/find "$root/soc/src" -type f -name '*.scala'
      fi
      if [ -d "$root/deps/ditdah-a1/ditdah_a1/src" ]; then
        if [ "$hasSocProtocols" = "1" ]; then
          ${pkgs.findutils}/bin/find "$root/deps/ditdah-a1/ditdah_a1/src" -type f -name '*.scala' \
            ! -path '*/protocols/StandardProtocols.scala'
        else
          ${pkgs.findutils}/bin/find "$root/deps/ditdah-a1/ditdah_a1/src" -type f -name '*.scala'
        fi
      fi
      if [ -d "$root/deps/ditdah-e1/ditdah_e1/src" ]; then
        ${pkgs.findutils}/bin/find "$root/deps/ditdah-e1/ditdah_e1/src" -type f -name '*.scala' \
          ! -path '*/protocols/StandardProtocols.scala' \
          ! -name 'DitDahE1SynthekeSoc.scala'
      fi
      if [ -d "$root/deps/ditdah-e2/ditdah_e2/src" ]; then
        ${pkgs.findutils}/bin/find "$root/deps/ditdah-e2/ditdah_e2/src" -type f -name '*.scala' \
          ! -path '*/protocols/StandardProtocols.scala' \
          ! -name 'DitDahE2SynthekePlatform.scala'
      fi
    }

    mapfile -t scalaFiles < <(collectSources "$repoRoot" | ${pkgs.coreutils}/bin/sort)
    if [ "''${#scalaFiles[@]}" -eq 0 ]; then
      echo "ERROR: No Scala sources found under $repoRoot/soc/src or $repoRoot/deps" >&2
      exit 1
    fi

    cacheBase="''${DITDAH_SCALA_CACHE:-''${XDG_CACHE_HOME:-''${HOME:-/tmp}/.cache}/ditdah-soc-scala}"
    mkdir -p "$cacheBase"
    srcHash=$(
      {
        printf '%s\n' "${pkgs.scala-cli}" ${scalaCompileArgs}
        printf '%s\0' "''${scalaFiles[@]}" | ${pkgs.findutils}/bin/xargs -0 ${pkgs.coreutils}/bin/sha256sum
      } | ${pkgs.coreutils}/bin/sha256sum | ${pkgs.coreutils}/bin/cut -c1-24
    )
    entryDir="$cacheBase/$srcHash"
    lockFile="$cacheBase/$srcHash.lock"
    if [ ! -f "$entryDir/ready" ]; then
      (
        ${pkgs.util-linux}/bin/flock 9
        if [ ! -f "$entryDir/ready" ]; then
          rm -rf "$entryDir"
          mkdir -p "$entryDir/ws"
          trap 'if [ ! -f "$entryDir/ready" ]; then rm -rf "$entryDir"; fi' EXIT
          ${pkgs.scala-cli}/bin/scala-cli compile --print-classpath ${scalaCompileArgs} \
            --workspace "$entryDir/ws" "''${scalaFiles[@]}" | ${pkgs.coreutils}/bin/tail -n 1 > "$entryDir/cp.txt"
          test -s "$entryDir/cp.txt"
          touch "$entryDir/ready"
        fi
      ) 9>"$lockFile"
    fi
    cpStr=$(<"$entryDir/cp.txt")
    export PATH="${pkgs.circt-install}/bin:$PATH"
    exec ${pkgs.jdk25}/bin/java \
      --enable-native-access=ALL-UNNAMED \
      --enable-preview \
      -Djava.library.path=${javaLibraryPath} \
      -cp "$cpStr" \
      "$mainClass" "$@"
  '';

  ditdahSocElaborate = pkgs.writeShellScriptBin "ditdah-soc-elaborate" ''
    set -euo pipefail
    export PATH="${pkgs.circt-install}/bin:$PATH"
    exec ${ditdahSocScala}/bin/ditdah-soc-scala \
      --main-class com.vowstar.ditdah.soc.DitDahSocMain -- "$@"
  '';

  yosysSlang = pkgs.stdenv.mkDerivation {
    pname = "yosys-slang";
    version = "3251530";
    src = pkgs.fetchgit {
      url = "https://github.com/povik/yosys-slang";
      rev = "3251530961e0e8a8054098c9bb8376474958944a";
      fetchSubmodules = true;
      hash = "sha256-e3DPddB5dQeA7EvUxO5wl7GwhI6bSoAulADl2MDIk70=";
    };
    nativeBuildInputs = [ pkgs.cmake pkgs.pkg-config pkgs.python3 ];
    buildInputs = [ pkgs.yosys ];
    dontUseCmakeConfigure = true;
    buildPhase = ''
      runHook preBuild
      cmake -S . -B build \
        -DYOSYS_CONFIG=${pkgs.yosys}/bin/yosys-config \
        -DCMAKE_BUILD_TYPE=Release \
        -DSLANG_INCLUDE_TESTS=OFF \
        -DSLANG_USE_CPPTRACE=OFF \
        -DBUILD_TESTING=OFF
      cmake --build build -j$NIX_BUILD_CORES
      runHook postBuild
    '';
    installPhase = ''
      runHook preInstall
      install -Dm755 build/slang.so "$out/share/yosys/plugins/slang.so"
      runHook postInstall
    '';
    passthru.plugin = "slang";
  };

  yosysWithSlang = pkgs.yosys.withPlugins [ yosysSlang ];
  sbyWithSlang = pkgs.sby.override { yosys = yosysWithSlang; };
in
{
  inherit
    zaoziSyntheke
    jar
    stdlibJar
    javaLibraryPath
    scalaCompileArgs
    ditdahSocScala
    ditdahSocElaborate
    yosysSlang
    yosysWithSlang
    sbyWithSlang
    ;
}
