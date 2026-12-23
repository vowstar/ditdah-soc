# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
{ pkgs, toolchain }:
let
  designSpecs = {
    single-a1 = {
      name = "single_a1";
      manifest = ../designs/single_a1.toml;
    };
    single-a3 = {
      name = "single_a3";
      manifest = ../designs/single_a3.toml;
    };
    single-e1 = {
      name = "single_e1";
      manifest = ../designs/single_e1.toml;
    };
    single-e2 = {
      name = "single_e2";
      manifest = ../designs/single_e2.toml;
    };
    hetero-a1-e1-e2 = {
      name = "hetero_a1_e1_e2";
      manifest = ../designs/hetero_a1_e1_e2.toml;
    };
    hetero-a3-a1-e1-e2 = {
      name = "hetero_a3_a1_e1_e2";
      manifest = ../designs/hetero_a3_a1_e1_e2.toml;
    };
    vu13p-4h-rvv-stress = {
      name = "vu13p_4h_rvv_stress";
      manifest = ../designs/vu13p_4h_rvv_stress.toml;
    };
    a3-4h-chi-l3-rvv = {
      name = "a3_4h_chi_l3_rvv";
      manifest = ../designs/a3_4h_chi_l3_rvv.toml;
    };
  };

  mkDesignApp = attr: spec:
    let
      runner = pkgs.writeShellScriptBin "elaborate-${attr}" ''
        set -euo pipefail
        outDir="''${DITDAH_SOC_OUT:-build/${spec.name}}"
        exec ${toolchain.ditdahSocElaborate}/bin/ditdah-soc-elaborate \
          --design "${spec.name}" \
          --manifest "designs/${spec.name}.toml" \
          --output "$outDir" \
          "$@"
      '';
    in
    {
      type = "app";
      program = "${runner}/bin/elaborate-${attr}";
    };

  mkDesignManifestPkg = attr: spec:
    let
      parsed = builtins.fromTOML (builtins.readFile spec.manifest);
    in
    pkgs.writeTextFile {
      name = "ditdah-soc-${attr}-manifest.json";
      text = builtins.toJSON parsed;
    };
in
{
  apps = pkgs.lib.mapAttrs mkDesignApp designSpecs;
  packages = pkgs.lib.mapAttrs mkDesignManifestPkg designSpecs;
}
