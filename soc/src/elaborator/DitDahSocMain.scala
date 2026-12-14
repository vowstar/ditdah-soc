// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc

import com.vowstar.ditdah.a1.DitDahA1Parameter
import java.nio.file.{Files, Path, StandardCopyOption}
import me.jiuyang.syntheke.circt.Elaborator
import scala.jdk.CollectionConverters.*
import scala.util.matching.Regex

object DitDahSocMain:
  private val validDesigns = Seq(
    "single_a1",
    "single_e1",
    "single_e2",
    "hetero_a1_e1_e2",
    "vu13p_4h_rvv_stress"
  )

  private def usage(): Nothing =
    throw IllegalArgumentException(
      s"Usage: ditdah-soc-elaborate --design <${validDesigns.mkString("|")}> " +
        "[--manifest path.toml] --output <dir> [--clock-hz HZ] [--baud N] " +
        "[--mode negotiate|elaborate] [--formal-layers]"
    )

  private def runProcess(cmd: Seq[String], workDir: Path): Unit =
    val pb = new ProcessBuilder(cmd.asJava)
    pb.directory(workDir.toFile)
    pb.inheritIO()
    val rc = pb.start().waitFor()
    if rc != 0 then
      throw RuntimeException(s"Command failed (exit $rc): ${cmd.mkString(" ")}")

  private def inlineIncludes(file: Path, libDir: Path): String =
    val includeRe: Regex = """`include\s+"([^"]+)"""".r
    val text = Files.readString(file)
    includeRe.replaceAllIn(
      text,
      m =>
        val name = m.group(1)
        val candidates = Seq(libDir.resolve("RISCV").resolve(name), libDir.resolve(name))
        val target = candidates.find(Files.isRegularFile(_)).getOrElse(
          throw RuntimeException(s"Missing arithmetic header $name under $libDir")
        )
        Regex.quoteReplacement(inlineIncludes(target, libDir))
    )

  private def bundleFpuVerilog(rtlDir: Path, repoRoot: Path, cpuParamOpt: Option[DitDahA1Parameter]): Unit =
    cpuParamOpt.foreach { cpu =>
      val needScalar = cpu.floatingPointBits > 0 && Files.isRegularFile(rtlDir.resolve("DitDahA1Backend.sv"))
      val needVector = cpu.enableVector && (
        Files.isRegularFile(rtlDir.resolve("DitDahA1VectorFp.sv")) ||
          Files.isRegularFile(rtlDir.resolve("DitDahA1VectorTop.sv")) ||
          Files.isRegularFile(rtlDir.resolve("DitDahA1Backend.sv"))
      )
      if needScalar || needVector then
        val a1Rtl = repoRoot.resolve("deps/ditdah-a1/rtl")
        val libDir = a1Rtl.resolve("ieee754")
        if needScalar then
          Files.copy(a1Rtl.resolve("DitDahA1Fpu.sv"), rtlDir.resolve("DitDahA1Fpu.sv"), StandardCopyOption.REPLACE_EXISTING)
        if needVector then
          Files.copy(a1Rtl.resolve("DitDahA1VectorFpu.sv"), rtlDir.resolve("DitDahA1VectorFpu.sv"), StandardCopyOption.REPLACE_EXISTING)
        val vFiles = Files.walk(libDir).iterator().asScala
          .filter(p => Files.isRegularFile(p) && p.getFileName.toString.endsWith(".v"))
          .toSeq.sortBy(_.toString)
        val combined = vFiles.map(inlineIncludes(_, libDir)).mkString("\n")
        Files.writeString(rtlDir.resolve("DitDahA1FloatLibrary.sv"), combined)
    }

  private def parseManifestClock(manifestPath: Path): (Option[Long], Option[Int]) =
    if !Files.isRegularFile(manifestPath) then (None, None)
    else
      val lines = Files.readAllLines(manifestPath).asScala
      var clkOpt = Option.empty[Long]
      var baudOpt = Option.empty[Int]
      for raw <- lines do
        val line = raw.trim
        if line.startsWith("sys_hz") && line.contains("=") then
          clkOpt = Some(line.split("=", 2)(1).trim.toLong)
        else if line.startsWith("uart_baud") && line.contains("=") then
          baudOpt = Some(line.split("=", 2)(1).trim.toInt)
      (clkOpt, baudOpt)

  def main(args: Array[String]): Unit =
    var designOpt = Option.empty[String]
    var manifestOpt = Option.empty[Path]
    var outputDirOpt = Option.empty[Path]
    var clockHzOpt = Option.empty[Long]
    var baudOpt = Option.empty[Int]
    var mode = "elaborate"
    var formalLayers = false

    var i = 0
    while i < args.length do
      args(i) match
        case "--design" if i + 1 < args.length =>
          designOpt = Some(args(i + 1)); i += 2
        case "--manifest" if i + 1 < args.length =>
          manifestOpt = Some(Path.of(args(i + 1))); i += 2
        case "--output" if i + 1 < args.length =>
          outputDirOpt = Some(Path.of(args(i + 1))); i += 2
        case "--clock-hz" if i + 1 < args.length =>
          clockHzOpt = Some(args(i + 1).toLong); i += 2
        case "--baud" if i + 1 < args.length =>
          baudOpt = Some(args(i + 1).toInt); i += 2
        case "--mode" if i + 1 < args.length =>
          mode = args(i + 1); i += 2
        case "--formal-layers" =>
          formalLayers = true; i += 1
        case _ => usage()

    val design = designOpt.getOrElse(usage())
    val repoRoot = Path.of(sys.env.getOrElse("DITDAH_SOC_ROOT", ".")).toAbsolutePath.normalize()
    val manifestPath = manifestOpt.getOrElse(repoRoot.resolve(s"designs/$design.toml"))
    val (mClk, mBaud) = parseManifestClock(manifestPath)
    val clockHz = clockHzOpt.orElse(mClk).getOrElse(40000000L)
    val baudRate = baudOpt.orElse(mBaud).getOrElse(115200)
    val outDir = outputDirOpt.getOrElse(repoRoot.resolve(s"build/$design")).toAbsolutePath.normalize()

    val built = design match
      case "single_a1"           => SingleA1Soc.build(clockHz, baudRate, enableFormalLayers = formalLayers)
      case "single_e1"           => SingleE1Soc.build(clockHz, baudRate, enableFormalLayers = formalLayers)
      case "single_e2"           => SingleE2Soc.build(clockHz, baudRate, enableFormalLayers = formalLayers)
      case "hetero_a1_e1_e2"     => HeteroA1E1E2Soc.build(clockHz, baudRate, enableFormalLayers = formalLayers)
      case "vu13p_4h_rvv_stress" => Vu13p4hRvvStressSoc.build(clockHz, baudRate, enableFormalLayers = formalLayers)
      case other                 => throw IllegalArgumentException(s"Unknown design '$other'; expected one of ${validDesigns.mkString(", ")}")

    Files.createDirectories(outDir)
    Files.writeString(outDir.resolve("addr_map.json"), ujson.write(built.addrMap, indent = 2) + "\n")
    Files.writeString(outDir.resolve("syntheke_spec.json"), ujson.write(built.spec, indent = 2) + "\n")

    if mode == "negotiate" then
      println(s"[syntheke] Negotiated $design (${built.topModule}) -> $outDir")
      return
    else if mode != "elaborate" then
      usage()

    val mlirDir = outDir.resolve("mlirbc")
    if Files.exists(mlirDir) then os.remove.all(os.Path(mlirDir))
    os.makeDir.all(os.Path(mlirDir))

    val units = os.dynamicPwd.withValue(os.Path(mlirDir)) {
      Elaborator.elaborate(Seq(built.resolved))
    }
    println(s"[syntheke] Elaborated ${units.size} unit(s) for $design -> $mlirDir")

    val metaJson = ujson.read(Files.readString(mlirDir.resolve("metadata.json"))).arr
    require(metaJson.nonEmpty, s"Syntheke metadata.json has no units in $mlirDir")

    val mlirFiles = scala.collection.mutable.LinkedHashSet[String]()
    for unit <- metaJson do
      val circuit = unit("circuit").str
      for fname <- unit("files").arr do
        mlirFiles += mlirDir.resolve(circuit).resolve(fname.str).toAbsolutePath.normalize().toString

    val topCircuit = metaJson.last("circuit").str
    val linked = outDir.resolve(s"$topCircuit.linked.mlirbc")
    val firldCmd = Seq("firld") ++ mlirFiles.toSeq ++ Seq(
      "--base-circuit", topCircuit,
      "--no-mangle",
      "--emit-bytecode",
      "-o", linked.toString
    )
    runProcess(firldCmd, outDir)

    val rtlDir = outDir.resolve("rtl")
    if Files.exists(rtlDir) then os.remove.all(os.Path(rtlDir))
    Files.createDirectories(rtlDir)

    val lowerOpts =
      "noAlwaysComb,disallowLocalVariables,locationInfoStyle=none" +
        (if formalLayers then ",verifLabels" else "")
    val firtoolCmd = Seq(
      "firtool",
      linked.toString,
      "--split-verilog",
      "-disable-all-randomization",
      s"--lowering-options=$lowerOpts"
    ) ++ (if formalLayers then Seq("--verification-flavor=sva") else Seq.empty) ++ Seq("-o", rtlDir.toString)
    runProcess(firtoolCmd, outDir)

    // Separate Formal/DV layer files from clean simulation/synthesis filelist.f
    val formalDir = rtlDir.resolve("formal")
    if formalLayers then Files.createDirectories(formalDir)
    val formalFiles = scala.collection.mutable.ArrayBuffer[String]()

    for p <- Files.list(rtlDir).iterator().asScala.toSeq if Files.isRegularFile(p) do
      val name = p.getFileName.toString
      val isFormal = name.contains("Formal") && (name.startsWith("layers-") || name.endsWith(".sv"))
      val isNonSynthLayer = name.startsWith("layers-") || name.startsWith("ref_") || name.endsWith("_DV.sv") || name.contains("_Formal")
      if isFormal && formalLayers then
        Files.move(p, formalDir.resolve(name), StandardCopyOption.REPLACE_EXISTING)
        formalFiles += name
      else if isNonSynthLayer then
        Files.deleteIfExists(p)

    if formalLayers then
      val sortedFormal = formalFiles.sorted
      Files.writeString(formalDir.resolve("filelist.f"), sortedFormal.mkString("\n") + (if sortedFormal.nonEmpty then "\n" else ""))
      for (sub, suffix) <- Seq(("safety.f", "Safety"), ("assume.f", "Assume"), ("cover.f", "Cover"), ("liveness.f", "Liveness")) do
        val matched = sortedFormal.filter(n => n.contains(s"Formal-$suffix") || n.contains(s"Formal_$suffix"))
        Files.writeString(formalDir.resolve(sub), matched.mkString("\n") + (if matched.nonEmpty then "\n" else ""))

    bundleFpuVerilog(rtlDir, repoRoot, built.a1CpuParameter)

    val svFiles = Files.list(rtlDir).iterator().asScala
      .filter(p => Files.isRegularFile(p) && p.getFileName.toString.endsWith(".sv"))
      .map(_.getFileName.toString)
      .toSeq.sorted
    require(svFiles.contains(s"$topCircuit.sv"), s"Expected top SV $topCircuit.sv missing in $rtlDir")
    Files.writeString(rtlDir.resolve("filelist.f"), svFiles.mkString("\n") + "\n")
    Files.copy(outDir.resolve("addr_map.json"), rtlDir.resolve("addr_map.json"), StandardCopyOption.REPLACE_EXISTING)
    Files.copy(outDir.resolve("syntheke_spec.json"), rtlDir.resolve("syntheke_spec.json"), StandardCopyOption.REPLACE_EXISTING)

    println(s"[syntheke] Generated ${svFiles.size} RTL file(s) -> $rtlDir/filelist.f" +
      (if formalLayers then s" (+ ${formalFiles.size} formal layer file(s) -> $formalDir/filelist.f)" else ""))
