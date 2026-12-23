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

  # Compiles unified Scala sources (soc/src + deps/ditdah-{a1,a3,e1,e2}) with content-addressed cache.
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

    compileUnit() {
      local unitName="$1"
      local extraCp="$2"
      shift 2
      local -a unitFiles=("$@")
      LAST_CLS=""
      LAST_FULL_CP=""
      if [ "''${#unitFiles[@]}" -eq 0 ]; then
        return 0
      fi
      local -a extraArgs=()
      if [ -n "$extraCp" ]; then
        local IFS=':'
        local p
        for p in $extraCp; do
          if [ -n "$p" ]; then
            extraArgs+=(--extra-jars "$p")
          fi
        done
      fi
      local uHash
      uHash=$(
        {
          printf '%s\n' "$unitName" "${pkgs.scala-cli}" ${scalaCompileArgs} "$extraCp"
          printf '%s\0' "''${unitFiles[@]}" | ${pkgs.findutils}/bin/xargs -0 ${pkgs.coreutils}/bin/sha256sum
        } | ${pkgs.coreutils}/bin/sha256sum | ${pkgs.coreutils}/bin/cut -c1-24
      )
      local uDir="$cacheBase/''${unitName}-''${uHash}"
      local uLock="$cacheBase/''${unitName}-''${uHash}.lock"
      if [ ! -f "$uDir/ready" ]; then
        (
          ${pkgs.util-linux}/bin/flock 9
          if [ ! -f "$uDir/ready" ]; then
            rm -rf "$uDir"
            mkdir -p "$uDir/ws"
            trap 'if [ ! -f "$uDir/ready" ]; then rm -rf "$uDir"; fi' EXIT
            local fullCp
            fullCp=$(
              JAVA_TOOL_OPTIONS="''${JAVA_TOOL_OPTIONS:+$JAVA_TOOL_OPTIONS }-Xmx4g" \
                ${pkgs.scala-cli}/bin/scala-cli compile --print-classpath ${scalaCompileArgs} \
                "''${extraArgs[@]}" --workspace "$uDir/ws" "''${unitFiles[@]}" \
                | ${pkgs.coreutils}/bin/tail -n 1
            )
            local clsDir="''${fullCp%%:*}"
            test -d "$clsDir"
            printf '%s\n' "$clsDir" > "$uDir/cls.txt"
            printf '%s\n' "$fullCp" > "$uDir/cp.txt"
            touch "$uDir/ready"
          fi
        ) 9>"$uLock"
      fi
      LAST_CLS=$(<"$uDir/cls.txt")
      LAST_FULL_CP=$(<"$uDir/cp.txt")
    }

    cacheBase="''${DITDAH_SCALA_CACHE:-''${XDG_CACHE_HOME:-''${HOME:-/tmp}/.cache}/ditdah-soc-scala}"
    mkdir -p "$cacheBase"

    protoFiles=()
    if [ -d "$repoRoot/soc/src/protocols" ]; then
      mapfile -t protoFiles < <(${pkgs.findutils}/bin/find "$repoRoot/soc/src/protocols" -type f -name '*.scala' | ${pkgs.coreutils}/bin/sort)
    fi
    hasSocProtocols=0
    if [ "''${#protoFiles[@]}" -gt 0 ] && ${pkgs.gnugrep}/bin/grep -rql "object Axi4Protocol" "$repoRoot/soc/src/protocols" 2>/dev/null; then
      hasSocProtocols=1
    fi

    protoCls=""
    if [ "''${#protoFiles[@]}" -gt 0 ]; then
      compileUnit "protocols" "" "''${protoFiles[@]}"
      protoCls="$LAST_CLS"
    fi

    coreCls="$protoCls"
    appendCls() {
      if [ -n "$1" ]; then
        coreCls="''${coreCls:+$coreCls:}$1"
      fi
    }

    if [ -d "$repoRoot/deps/ditdah-e1/ditdah_e1/src" ]; then
      mapfile -t e1Files < <(
        ${pkgs.findutils}/bin/find "$repoRoot/deps/ditdah-e1/ditdah_e1/src" -type f -name '*.scala' \
          ! -path '*/protocols/StandardProtocols.scala' \
          ! -name 'DitDahE1SynthekeSoc.scala' | ${pkgs.coreutils}/bin/sort
      )
      compileUnit "ditdah-e1" "$protoCls" "''${e1Files[@]}"
      appendCls "$LAST_CLS"
    fi

    if [ -d "$repoRoot/deps/ditdah-e2/ditdah_e2/src" ]; then
      mapfile -t e2Files < <(
        ${pkgs.findutils}/bin/find "$repoRoot/deps/ditdah-e2/ditdah_e2/src" -type f -name '*.scala' \
          ! -path '*/protocols/StandardProtocols.scala' \
          ! -name 'DitDahE2SynthekePlatform.scala' | ${pkgs.coreutils}/bin/sort
      )
      compileUnit "ditdah-e2" "$protoCls" "''${e2Files[@]}"
      appendCls "$LAST_CLS"
    fi

    if [ -d "$repoRoot/deps/ditdah-a1/ditdah_a1/src" ]; then
      if [ "$hasSocProtocols" = "1" ]; then
        mapfile -t a1Files < <(
          ${pkgs.findutils}/bin/find "$repoRoot/deps/ditdah-a1/ditdah_a1/src" -type f -name '*.scala' \
            ! -path '*/protocols/StandardProtocols.scala' | ${pkgs.coreutils}/bin/sort
        )
      else
        mapfile -t a1Files < <(
          ${pkgs.findutils}/bin/find "$repoRoot/deps/ditdah-a1/ditdah_a1/src" -type f -name '*.scala' | ${pkgs.coreutils}/bin/sort
        )
      fi
      compileUnit "ditdah-a1" "$protoCls" "''${a1Files[@]}"
      appendCls "$LAST_CLS"
    fi

    if [ -d "$repoRoot/deps/ditdah-a3/ditdah_a3/src" ]; then
      mapfile -t a3Files < <(
        ${pkgs.findutils}/bin/find "$repoRoot/deps/ditdah-a3/ditdah_a3/src" -type f -name '*.scala' | ${pkgs.coreutils}/bin/sort
      )
      compileUnit "ditdah-a3" "" "''${a3Files[@]}"
      appendCls "$LAST_CLS"
    fi

    socFiles=()
    if [ -d "$repoRoot/soc/src" ]; then
      mapfile -t socFiles < <(
        ${pkgs.findutils}/bin/find "$repoRoot/soc/src" -type f -name '*.scala' \
          ! -path "$repoRoot/soc/src/protocols/*" | ${pkgs.coreutils}/bin/sort
      )
    fi
    if [ "''${#socFiles[@]}" -eq 0 ]; then
      echo "ERROR: No Scala sources found under $repoRoot/soc/src" >&2
      exit 1
    fi
    compileUnit "ditdah-soc" "$coreCls" "''${socFiles[@]}"
    cpStr="$LAST_FULL_CP"
    export PATH="${pkgs.circt-install}/bin:$PATH"
    exec ${pkgs.jdk25}/bin/java \
      -Xmx4g \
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
