// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc

import com.vowstar.ditdah.a1.{
  DitDahA1ChiExtSyntheke,
  DitDahA1Module,
  DitDahA1Parameter,
  DitDahA1StressGen,
  DitDahA1StressGenParameter,
  DitDahA1SynthekeFpga,
  DitDahA1SynthekePlic,
  DitDahA1SynthekePlicParameter,
  DitDahA1Uart16550,
  DitDahA1Uart16550Parameter,
  given
}
import com.vowstar.ditdah.a3.DitDahA3Parameter
import com.vowstar.ditdah.e1.DitDahE1Module
import com.vowstar.ditdah.protocol.*
import com.vowstar.ditdah.soc.ip.*
import com.vowstar.ditdah.soc.subsystems.*
import me.jiuyang.syntheke.*
import me.jiuyang.syntheke.zaozi.zaozi
import upickle.default.writeJs

final case class HeteroSocPorts(
  clock: InwardBoundary[ClockProtocol.type],
  reset: InwardBoundary[ResetProtocol.type],
  mem: OutwardBoundary[Axi4Protocol.type],
  uart0: OutwardBoundary[UartProtocol.type],
  uart1: OutwardBoundary[UartProtocol.type],
  uart2: OutwardBoundary[UartProtocol.type],
  e1Jtag: Vector[InwardBoundary[JtagProtocol.type]],
  a1Status: OutwardBoundary[SocStatusProtocol.type],
  e1Status: OutwardBoundary[E1StatusProtocol.type],
  e2Status: OutwardBoundary[SocStatusProtocol.type]
)

final case class HeteroMpwSocPorts(
  clock: InwardBoundary[ClockProtocol.type],
  a1Clock: InwardBoundary[ClockProtocol.type],
  e1Clock: InwardBoundary[ClockProtocol.type],
  e2Clock: InwardBoundary[ClockProtocol.type],
  reset: InwardBoundary[ResetProtocol.type],
  warmReset: InwardBoundary[ResetProtocol.type],
  rtcTick: InwardBoundary[PulseProtocol.type],
  dft: InwardBoundary[SocDftProtocol.type],
  bringup: InwardBoundary[SocBringupProtocol.type],
  a1Power: OutwardBoundary[SocPowerQChannelProtocol.type],
  mem: OutwardBoundary[Axi4Protocol.type],
  uart0: OutwardBoundary[UartProtocol.type],
  uart1: OutwardBoundary[UartProtocol.type],
  uart2: OutwardBoundary[UartProtocol.type],
  a1Jtag: InwardBoundary[JtagProtocol.type],
  e1Jtag: InwardBoundary[JtagProtocol.type],
  e2Jtag: InwardBoundary[JtagProtocol.type],
  a1Status: OutwardBoundary[SocA1StatusProtocol.type],
  e1Status: OutwardBoundary[SocE1MpwStatusProtocol.type],
  e2Status: OutwardBoundary[SocE2MpwStatusProtocol.type]
)

final case class SocBuildResult(
  designName: String,
  topModule: String,
  resolved: ResolvedDesign[?],
  addrMap: ujson.Obj,
  spec: ujson.Obj,
  a1CpuParameter: Option[DitDahA1Parameter],
  a3CpuParameter: Option[DitDahA3Parameter] = None
)

object SingleA1Soc:
  def build(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    ramBytes: BigInt = BigInt("00100000", 16),
    enableFormalLayers: Boolean = false,
    chiInterconnect: Boolean = false,
    chiTopology: String = "Crossbar",
    chiPipelineStages: Int = 1,
    chiLCreditDepth: Int = 4
  ): SocBuildResult =
    val cfg = AppA1Subsystem.sim1hConfig(
      clockHz = clockHz,
      baudRate = baudRate,
      ramBytes = ramBytes,
      enableStressGen = true,
      enableUartBridge = true,
      exposeUbridgeTaps = false,
      enableFormalLayers = enableFormalLayers,
      chiInterconnect = chiInterconnect,
      chiTopology = chiTopology,
      chiPipelineStages = chiPipelineStages,
      chiLCreditDepth = chiLCreditDepth
    ).copy(moduleName = "DitDahSocSingleA1")

    val resolved = AppA1Subsystem.build(cfg).negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"SingleA1Soc unresolved connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )

    val a1Regions = cfg.memRegions ++ Vector(
      AddressRange("aclint", BigInt("02000000", 16), BigInt("00010000", 16)),
      cfg.plicRegion,
      cfg.uartRegion
    ) ++ cfg.stressRegion.toVector ++ cfg.ubridgeRegion.toVector

    val addrMap = ujson.Obj(
      "design" -> ujson.Str("single_a1"),
      "top_module" -> ujson.Str(cfg.moduleName),
      "domains" -> ujson.Obj(
        "a1" -> ujson.Obj(
          "isa" -> ujson.Str("RV64GC"),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "timebase_hz" -> ujson.Num(cfg.timebaseHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str(f"0x${cfg.cpu.resetVector}%x"),
          "coherent_dma" -> ujson.Bool(cfg.cpu.enableCoherentDmaPort),
          "chi_interconnect" -> ujson.Bool(cfg.cpu.chiInterconnect),
          "chi_topology" -> ujson.Str(cfg.cpu.chiTopology),
          "regions" -> writeJs(a1Regions)
        )
      )
    )
    val spec = ujson.Obj(
      "design" -> ujson.Str("single_a1"),
      "topModule" -> ujson.Str(cfg.moduleName),
      "topology" -> writeJs(resolved.spec),
      "domains" -> Export.domains(resolved),
      "edges" -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "generators" -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_))),
      "cpuParameter" -> writeJs(cfg.cpu)
    )
    SocBuildResult("single_a1", cfg.moduleName, resolved, addrMap, spec, Some(cfg.cpu))

object SingleE1Soc:
  def build(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    sramBytes: Int = 131072,
    enableFormalLayers: Boolean = false
  ): SocBuildResult =
    val cfg = McuE1Config(
      moduleName = "DitDahSocSingleE1",
      clockHz = clockHz,
      baudRate = baudRate,
      sramBytes = sramBytes,
      enableFormalLayers = enableFormalLayers
    )
    val resolved = McuE1Subsystem.build(cfg).negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"SingleE1Soc unresolved connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )
    val addrMap = ujson.Obj(
      "design" -> ujson.Str("single_e1"),
      "top_module" -> ujson.Str(cfg.moduleName),
      "domains" -> ujson.Obj(
        "e1" -> ujson.Obj(
          "isa" -> ujson.Str("RV32EC"),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "timebase_hz" -> ujson.Num(cfg.timebaseHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str("0x00000000"),
          "regions" -> writeJs(Vector(cfg.sramRegion, cfg.clintRegion, cfg.uartRegion))
        )
      )
    )
    val spec = ujson.Obj(
      "design" -> ujson.Str("single_e1"),
      "topModule" -> ujson.Str(cfg.moduleName),
      "topology" -> writeJs(resolved.spec),
      "domains" -> Export.domains(resolved),
      "edges" -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "generators" -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_)))
    )
    SocBuildResult("single_e1", cfg.moduleName, resolved, addrMap, spec, None)

object SingleE2Soc:
  def build(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    sramBytes: Int = 131072,
    enableFormalLayers: Boolean = false
  ): SocBuildResult =
    val cfg = McuE2Config(
      moduleName = "DitDahSocSingleE2",
      clockHz = clockHz,
      baudRate = baudRate,
      sramBytes = sramBytes,
      enableFormalLayers = enableFormalLayers
    )
    val resolved = McuE2Subsystem.build(cfg).negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"SingleE2Soc unresolved connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )
    val addrMap = ujson.Obj(
      "design" -> ujson.Str("single_e2"),
      "top_module" -> ujson.Str(cfg.moduleName),
      "domains" -> ujson.Obj(
        "e2" -> ujson.Obj(
          "isa" -> ujson.Str("RV32IMAC_Zba_Zbb_Zbs"),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "timebase_hz" -> ujson.Num(cfg.timebaseHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str("0x00000000"),
          "regions" -> writeJs(Vector(cfg.sramRegion, cfg.clintRegion, cfg.uartRegion))
        )
      )
    )
    val spec = ujson.Obj(
      "design" -> ujson.Str("single_e2"),
      "topModule" -> ujson.Str(cfg.moduleName),
      "topology" -> writeJs(resolved.spec),
      "domains" -> Export.domains(resolved),
      "edges" -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "generators" -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_)))
    )
    SocBuildResult("single_e2", cfg.moduleName, resolved, addrMap, spec, None)

object HeteroA1E1E2Soc:
  private val socClkDef    = zaozi(DitDahSocClkDist)
  private val socRstDef    = zaozi(DitDahSocRstDist)
  private val fanClkDef    = zaozi(DitDahFanoutClk)
  private val fanRstDef    = zaozi(DitDahFanoutRst)
  private val timebaseDef  = zaozi(DitDahSocTimebase)
  private val a1CpuDef       = zaozi(DitDahA1Module)
  private val a1MpwCpuDef    = zaozi(DitDahA1MpwCore)
  private val a1RouterDef    = zaozi(DitDahA1SocAxiRouter)
  private val a1PlicDef      = zaozi(DitDahA1SynthekePlic)
  private val a1StressDef    = zaozi(DitDahA1StressGen)
  private val uartDef        = zaozi(DitDahA1Uart16550)
  private val ubridgeDef     = zaozi(DitDahUartBridge)
  private val e1CpuDef       = zaozi(DitDahE1Module)
  private val e1MpwCpuDef    = zaozi(DitDahE1MpwCore)
  private val e2CpuDef       = zaozi(DitDahE2AxiLiteCore)
  private val xbar32Def      = zaozi(DitDahAxiLiteXbar32)
  private val sram32Def      = zaozi(DitDahAxiLiteSram32)
  private val clint32Def     = zaozi(DitDahClintTimer32)
  private val timeSinkDef    = zaozi(DitDahTimeValueSink)
  private val rstSinkDef     = zaozi(DitDahResetSink)
  private val rstOrDef       = zaozi(DitDahResetOr)
  private val dftFanDef      = zaozi(DitDahSocDftFanout)
  private val bringupFanDef  = zaozi(DitDahSocBringupFanout)
  private val pulseFanDef    = zaozi(DitDahPulseFanout3)
  private val l2aBridgeDef   = zaozi(DitDahAxiLiteToAxi4Bridge)
  private val teeDef       = zaozi(DitDahUartTee)
  private val tapDef       = zaozi(DitDahUartRxTap)

  def build(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    ramBytes: BigInt = BigInt("00100000", 16),
    enableFormalLayers: Boolean = false,
    chiInterconnect: Boolean = false,
    chiTopology: String = "Crossbar",
    chiPipelineStages: Int = 1,
    chiLCreditDepth: Int = 4
  ): SocBuildResult =
    val a1Cfg = AppA1Subsystem.sim1hConfig(
      clockHz = clockHz,
      baudRate = baudRate,
      ramBytes = ramBytes,
      enableStressGen = true,
      enableUartBridge = true,
      exposeUbridgeTaps = true,
      enableFormalLayers = enableFormalLayers,
      chiInterconnect = chiInterconnect,
      chiTopology = chiTopology,
      chiPipelineStages = chiPipelineStages,
      chiLCreditDepth = chiLCreditDepth
    )
    val e1Cfg = McuE1Config(clockHz = clockHz, baudRate = baudRate, enableFormalLayers = enableFormalLayers)
    val e2Cfg = McuE2Config(clockHz = clockHz, baudRate = baudRate, enableFormalLayers = enableFormalLayers)
    val topName = "DitDahSocHeteroA1E1E2"

    val design = wrapper(topName) {
      val sysClk = ClockDomain.Properties(frequencyHz = clockHz).declare
      val sysRst = ResetDomain.Properties(activeHigh = true, synchronous = true, clock = sysClk).declare
      val jtagClkOpt = Option.when(e1Cfg.effectiveJtag)(ClockDomain.Properties(frequencyHz = e1Cfg.jtagTckHz).declare)
      val rstShape = ResetProtocol.Shape(activeHigh = true, synchronous = true)
      val a1AxiShape = Axi4Protocol.Shape(
        addressBits = a1Cfg.cpu.physicalAddressBits,
        dataBits = a1Cfg.cpu.axiDataBits,
        idBits = a1Cfg.cpu.axiIdBits
      )
      val liteShape = Axi4LiteProtocol.Shape(addressBits = 32, dataBits = 32)
      val mcuUartAxiShape = a1AxiShape
      val cpuBurstLen = math.max(1, 512 / a1Cfg.cpu.axiDataBits)
      val cpuExclusive = a1Cfg.cpu.enableA && !a1Cfg.cpu.clusterInterconnect
      val hartCount = a1Cfg.cpu.hartCount
      val hasSeip = a1Cfg.cpu.enableSupervisorExternalInterrupt

      // Top-level SoC clock & reset distributors
      val socClk = generator(socClkDef)(using name = "soc_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val a1 = outward(ClockProtocol).derive(in)(Right(_))
        val e1 = outward(ClockProtocol).derive(in)(Right(_))
        val e2 = outward(ClockProtocol).derive(in)(Right(_))
        val bridge = outward(ClockProtocol).derive(in)(Right(_))
        val timebase = outward(ClockProtocol).derive(in)(Right(_))
        parameters { edge => edge(in).frequencyHz.toRight("SoC clk requires Hz").map(DitDahSocClkDistParameter(_)) }
        (in = in, a1 = a1, e1 = e1, e2 = e2, bridge = bridge, timebase = timebase)
      }
      val socRst = generator(socRstDef)(using name = "soc_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val a1 = outward(ResetProtocol).derive(in)(Right(_))
        val e1 = outward(ResetProtocol).derive(in)(Right(_))
        val e2 = outward(ResetProtocol).derive(in)(Right(_))
        val bridge = outward(ResetProtocol).derive(in)(Right(_))
        val timebase = outward(ResetProtocol).derive(in)(Right(_))
        parameters { edge => val r = edge(in); Right(DitDahSocRstDistParameter(r.activeHigh, r.synchronous, false)) }
        (in = in, a1 = a1, e1 = e1, e2 = e2, bridge = bridge, timebase = timebase)
      }

      // ================= A1 Application Domain =================
      val a1Clk = generator(fanClkDef)(using name = "a1_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = outward(ClockProtocol).derive(in)(Right(_))
        val o5 = outward(ClockProtocol).derive(in)(Right(_))
        val o6 = outward(ClockProtocol).derive(in)(Right(_))
        parameters { edge => edge(in).frequencyHz.toRight("A1 clk").map(DitDahFanoutClkParameter(_, 7)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }
      val a1Rst = generator(fanRstDef)(using name = "a1_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        val o4 = outward(ResetProtocol).derive(in)(Right(_))
        val o5 = outward(ResetProtocol).derive(in)(Right(_))
        val o6 = outward(ResetProtocol).derive(in)(Right(_))
        parameters { edge => val r = edge(in); Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, 7)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }
      val a1Tb = generator(timebaseDef)(using name = "a1_timebase") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val pulse = outward(PulseProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), PulseProtocol.Facts(cf, rf, a1Cfg.timebaseHz)))
            case _ => Left("A1 timebase clock/reset")
        }
        parameters { edge => Right(DitDahSocTimebaseParameter(edge(pulse).clockHz.getOrElse(clockHz), edge(pulse).targetHz, enableFormalLayers)) }
        (clock = clock, reset = reset, pulse = pulse)
      }
      val a1Cpu = generator(a1CpuDef)(using name = "a1_cpu") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val timeTick = inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, a1Cfg.timebaseHz)))
        val meip = inward(InterruptProtocol).fixed(Endpoint(hartCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val seip = Option.when(hasSeip)(inward(InterruptProtocol).fixed(Endpoint(hartCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh)))))
        val axi = outward(Axi4Protocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(a1AxiShape, Axi4Protocol.MasterFacts(cf, rf, maxBurstLen = cpuBurstLen, supportsExclusive = cpuExclusive)))
            case _ => Left("A1 CPU AXI")
        }
        val dmaAxi = Some(inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, a1Cfg.memRegions, maxBurstLen = 16))))
        val status = outward(SocStatusProtocol).derive(clock)(c => c.facts.toRight("A1 status").map(cf => Endpoint((), SocStatusProtocol.Facts(cf))))
        parameters { _ => Right(a1Cfg.cpu) }
        (clock = clock, reset = reset, timeTick = timeTick, meip = meip, seip = seip, axi = axi, dmaAxi = dmaAxi, status = status)
      }
      val a1Router = generator(a1RouterDef)(using name = "a1_router") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val cpu = inward(Axi4Protocol)
        val mem = outward(Axi4Protocol)
        val uart = outward(Axi4Protocol)
        val plic = outward(Axi4Protocol)
        val stress = Some(outward(Axi4Protocol))
        val ubridge = Some(outward(Axi4Protocol))

        val memPort = mem.derive(cpu)(Axi4Protocol.forwardMaster)
        val uartPort = uart.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false))))
        val plicPort = plic.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false))))
        val stressPort = stress.map(_.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false)))))
        val ubridgePort = ubridge.map(_.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false)))))
        val clintRegs = a1Cfg.cpu.localInterruptBase.map(b => AddressRange("clint", b, DitDahA1SynthekeFpga.defaultClintSize)).toVector
        val cpuPort = cpu.derive((memPort, uartPort, plicPort, stressPort.get, ubridgePort.get)) { case (m, u, p, s, b) =>
          Axi4Protocol.mergeSlaveFacts(a1AxiShape, sysClk, sysRst, Seq(m, u, p, s, b), clintRegs)
        }
        parameters { edge =>
          val c = edge(cpuPort)
          Right(DitDahA1SocAxiRouterParameter(
            addressBits = c.addressBits, dataBits = c.dataBits, idBits = c.idBits,
            uartRegion = edge(uartPort).regions.head, plicRegion = edge(plicPort).regions.head,
            stressRegion = Some(edge(stressPort.get).regions.head), ubridgeRegion = Some(edge(ubridgePort.get).regions.head),
            memRegions = edge(memPort).regions, enableFormalLayers = enableFormalLayers
          ))
        }
        (clock = clock, reset = reset, cpu = cpuPort, mem = memPort, uart = uartPort, plic = plicPort, stress = stressPort, ubridge = ubridgePort)
      }
      val a1Uart = generator(uartDef)(using name = "a1_uart0") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a1Cfg.uartRegion), maxBurstLen = 256)))
        val serial = outward(UartProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.DeviceFacts(cf, rf, baudRate, 16)))
            case _ => Left("A1 UART")
        }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A1 UART IRQ")
        }
        parameters { edge =>
          val a = edge(axi); val s = edge(serial)
          Right(DitDahA1Uart16550Parameter(a.addressBits, a.dataBits, a.idBits, s.clockHz.getOrElse(clockHz), s.baudRate, 2, enableFormalLayers))
        }
        (clock = clock, reset = reset, axi = axi, serial = serial, irq = irq)
      }
      val a1Plic = generator(a1PlicDef)(using name = "a1_plic") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a1Cfg.plicRegion), maxBurstLen = 256)))
        val uartIrq = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val stressIrq = Some(inward(InterruptProtocol).fixed(Endpoint(a1Cfg.stressIrqCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh)))))
        val meip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(hartCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("PLIC MEIP")
        }
        val seip = Option.when(hasSeip)(outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(hartCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("PLIC SEIP")
        })
        parameters { edge =>
          val a = edge(axi)
          Right(DitDahA1SynthekePlicParameter(a.addressBits, a.dataBits, a.idBits, hartCount, hasSeip, a.regions.head.base, a1Cfg.cpu.plicSources, a1Cfg.cpu.plicPriorityBits, a1Cfg.stressIrqCount, enableFormalLayers))
        }
        (clock = clock, reset = reset, axi = axi, uartIrq = uartIrq, stressIrq = stressIrq, meip = meip, seip = seip)
      }
      val a1Stress = generator(a1StressDef)(using name = "a1_stress_gen") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val ctrl = inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a1Cfg.stressRegion.get), maxBurstLen = 256)))
        val dma = outward(Axi4Protocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(a1AxiShape, Axi4Protocol.MasterFacts(cf, rf, maxBurstLen = 16)))
            case _ => Left("StressGen DMA")
        }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(a1Cfg.stressIrqCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("StressGen IRQ")
        }
        parameters { edge =>
          val c = edge(ctrl); val d = edge(dma)
          Right(DitDahA1StressGenParameter(c.addressBits, c.dataBits, c.idBits, d.dataBits, d.idBits, edge(irq).lines, math.max(1, a1Cfg.cpu.dmaMaxOutstanding), enableFormalLayers = enableFormalLayers))
        }
        (clock = clock, reset = reset, ctrl = ctrl, dma = dma, irq = irq)
      }
      val a1Ubridge = generator(ubridgeDef)(using name = "a1_uart_bridge") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a1Cfg.ubridgeRegion.get), maxBurstLen = 256)))
        val ch0 = inward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
        val ch1 = inward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
        parameters { edge =>
          val a = edge(axi)
          Right(DitDahUartBridgeParameter(a.addressBits, a.dataBits, a.idBits, a1Cfg.ubridgeRegion.get.base.toLong, enableFormalLayers = enableFormalLayers))
        }
        (clock = clock, reset = reset, axi = axi, ch0 = ch0, ch1 = ch1)
      }

      a1Clk.in <-- socClk.a1; a1Rst.in <-- socRst.a1
      a1Cpu.clock <-- a1Clk.o0; a1Router.clock <-- a1Clk.o1; a1Uart.clock <-- a1Clk.o2; a1Plic.clock <-- a1Clk.o3
      a1Tb.clock <-- a1Clk.o4; a1Stress.clock <-- a1Clk.o5; a1Ubridge.clock <-- a1Clk.o6
      a1Cpu.reset <-- a1Rst.o0; a1Router.reset <-- a1Rst.o1; a1Uart.reset <-- a1Rst.o2; a1Plic.reset <-- a1Rst.o3
      a1Tb.reset <-- a1Rst.o4; a1Stress.reset <-- a1Rst.o5; a1Ubridge.reset <-- a1Rst.o6
      a1Cpu.timeTick <-- a1Tb.pulse
      a1Router.cpu <-- a1Cpu.axi
      a1Uart.axi <-- a1Router.uart
      a1Plic.axi <-- a1Router.plic
      a1Stress.ctrl <-- a1Router.stress.get
      a1Cpu.dmaAxi.get <-- a1Stress.dma
      a1Ubridge.axi <-- a1Router.ubridge.get
      a1Plic.uartIrq <-- a1Uart.irq
      a1Plic.stressIrq.get <-- a1Stress.irq
      a1Cpu.meip <-- a1Plic.meip
      for sIn <- a1Cpu.seip; sOut <- a1Plic.seip do sIn <-- sOut

      // ================= E1 MCU Domain =================
      val e1CpuParam = e1Cfg.cpuParameter
      val e1Clk = generator(fanClkDef)(using name = "e1_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = outward(ClockProtocol).derive(in)(Right(_))
        val o5 = outward(ClockProtocol).derive(in)(Right(_))
        val o6 = outward(ClockProtocol).derive(in)(Right(_))
        parameters { edge => edge(in).frequencyHz.toRight("E1 clk").map(DitDahFanoutClkParameter(_, 7)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }
      val e1Rst = generator(fanRstDef)(using name = "e1_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        val o4 = outward(ResetProtocol).derive(in)(Right(_))
        val o5 = outward(ResetProtocol).derive(in)(Right(_))
        val o6 = outward(ResetProtocol).derive(in)(Right(_))
        parameters { edge => val r = edge(in); Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, 7)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }
      val e1Tb = generator(timebaseDef)(using name = "e1_timebase") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val pulse = outward(PulseProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), PulseProtocol.Facts(cf, rf, e1Cfg.timebaseHz)))
            case _ => Left("E1 timebase")
        }
        parameters { edge => Right(DitDahSocTimebaseParameter(edge(pulse).clockHz.getOrElse(clockHz), edge(pulse).targetHz, enableFormalLayers)) }
        (clock = clock, reset = reset, pulse = pulse)
      }
      val e1Cpu = generator(e1CpuDef)(using name = "e1_cpu") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = outward(Axi4LiteProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(liteShape, Axi4LiteProtocol.MasterFacts(cf, rf)))
            case _ => Left("E1 AXI4-Lite")
        }
        val msip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val mtip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val meip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val status = outward(E1StatusProtocol).derive(clock)(c => c.facts.toRight("E1 status").map(cf => Endpoint(E1StatusProtocol.Shape(e1CpuParam.hasExtendedStatus), E1StatusProtocol.Facts(cf))))
        val jtag = if e1CpuParam.enableJtag then
          jtagClkOpt.map(jClk =>
            inward(JtagProtocol).fixed(
              Endpoint(JtagProtocol.Shape(5), JtagProtocol.TargetFacts(tck = jClk, maxTckHz = Some(clockHz / 4L), idcode = e1CpuParam.jtagIdcode))
            )
          )
        else None
        val systemReset = Option.when(e1CpuParam.enableJtag)(outward(ResetProtocol).fixed(Endpoint(rstShape, sysRst)))
        parameters { _ => Right(e1CpuParam) }
        (clock = clock, reset = reset, axi = axi, msip = msip, mtip = mtip, meip = meip, status = status, jtag = jtag, systemReset = systemReset)
      }
      val e1Xbar = generator(xbar32Def)(using name = "e1_xbar") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val cpu = inward(Axi4LiteProtocol); val sram = outward(Axi4LiteProtocol); val clint = outward(Axi4LiteProtocol); val uart = outward(Axi4LiteProtocol)
        val sramP = sram.derive(cpu)(Axi4LiteProtocol.forwardMaster); val clintP = clint.derive(cpu)(Axi4LiteProtocol.forwardMaster); val uartP = uart.derive(cpu)(Axi4LiteProtocol.forwardMaster)
        val cpuP = cpu.derive((sramP, clintP, uartP)) { case (s, c, u) => Axi4LiteProtocol.mergeSlaveFacts(liteShape, sysClk, sysRst, Seq(s, c, u)) }
        parameters { edge => Right(DitDahAxiLiteXbar32Parameter(32, 32, edge(sramP).regions.head.copy(name = "sram"), edge(clintP).regions.head.copy(name = "clint"), edge(uartP).regions.head.copy(name = "uart"), enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, cpu = cpuP, sram = sramP, clint = clintP, uart = uartP)
      }
      val e1Sram = generator(sram32Def)(using name = "e1_sram") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4LiteProtocol).fixed(Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(e1Cfg.sramRegion))))
        parameters { _ => Right(DitDahAxiLiteSram32Parameter(e1Cfg.sramBytes, useVerilogMem = e1Cfg.useVerilogMem, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, axi = axi)
      }
      val e1Clint = generator(clint32Def)(using name = "e1_clint") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val timeTick = inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, e1Cfg.timebaseHz)))
        val axi = inward(Axi4LiteProtocol).fixed(Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(e1Cfg.clintRegion))))
        val msip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf))); case _ => Left("E1 msip") } }
        val mtip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf))); case _ => Left("E1 mtip") } }
        val timeValue = outward(TimeValueProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint((), TimeValueProtocol.Facts(cf, rf))); case _ => Left("E1 timeValue") } }
        parameters { _ => Right(DitDahClintTimer32Parameter(e1Cfg.clintRegion.base.toLong, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, timeTick = timeTick, axi = axi, msip = msip, mtip = mtip, timeValue = timeValue)
      }
      val e1TimeSink = generator(timeSinkDef)(using name = "e1_time_sink") {
        val in = inward(TimeValueProtocol).fixed(Endpoint((), TimeValueProtocol.Facts(sysClk, sysRst)))
        parameters { _ => Right(DitDahTimeValueSinkParameter()) }
        (in = in)
      }
      val e1Bridge = generator(l2aBridgeDef)(using name = "e1_uart_bridge") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val lite = inward(Axi4LiteProtocol); val axi = outward(Axi4Protocol)
        val axiP = axi.derive(lite)(l => l.facts.map(mf => Endpoint(mcuUartAxiShape, Axi4Protocol.MasterFacts(mf.clock, mf.reset, 1))).fold(Right(Endpoint.open(mcuUartAxiShape)))(Right(_)))
        val liteP = lite.derive(axiP)(a => a.facts.map(sf => Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sf.clock, sf.reset, sf.regions))).fold(Right(Endpoint.open(liteShape)))(Right(_)))
        parameters { _ => Right(DitDahAxiLiteToAxi4BridgeParameter(32, 32, a1AxiShape.addressBits, a1AxiShape.dataBits, a1AxiShape.idBits, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, lite = liteP, axi = axiP)
      }
      val e1Uart = generator(uartDef)(using name = "e1_uart1") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(mcuUartAxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(e1Cfg.uartRegion), 256)))
        val serial = outward(UartProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.DeviceFacts(cf, rf, baudRate, 16))); case _ => Left("E1 UART") } }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf))); case _ => Left("E1 UART IRQ") } }
        parameters { edge => val a = edge(axi); Right(DitDahA1Uart16550Parameter(a.addressBits, a.dataBits, a.idBits, edge(serial).clockHz.getOrElse(clockHz), edge(serial).baudRate, 2, enableFormalLayers)) }
        (clock = clock, reset = reset, axi = axi, serial = serial, irq = irq)
      }

      e1Clk.in <-- socClk.e1; e1Rst.in <-- socRst.e1
      e1Cpu.clock <-- e1Clk.o0; e1Xbar.clock <-- e1Clk.o1; e1Sram.clock <-- e1Clk.o2; e1Clint.clock <-- e1Clk.o3
      e1Bridge.clock <-- e1Clk.o4; e1Uart.clock <-- e1Clk.o5; e1Tb.clock <-- e1Clk.o6
      e1Cpu.reset <-- e1Rst.o0; e1Xbar.reset <-- e1Rst.o1; e1Sram.reset <-- e1Rst.o2; e1Clint.reset <-- e1Rst.o3
      e1Bridge.reset <-- e1Rst.o4; e1Uart.reset <-- e1Rst.o5; e1Tb.reset <-- e1Rst.o6
      e1Clint.timeTick <-- e1Tb.pulse
      e1Xbar.cpu <-- e1Cpu.axi; e1Sram.axi <-- e1Xbar.sram; e1Clint.axi <-- e1Xbar.clint
      e1Bridge.lite <-- e1Xbar.uart; e1Uart.axi <-- e1Bridge.axi
      e1Cpu.msip <-- e1Clint.msip; e1Cpu.mtip <-- e1Clint.mtip; e1Cpu.meip <-- e1Uart.irq
      e1TimeSink.in <-- e1Clint.timeValue
      e1Cpu.systemReset.foreach { sr =>
        val e1RstSink = generator(rstSinkDef)(using name = "e1_sys_rst_sink") {
          val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
          parameters { _ => Right(DitDahResetSinkParameter()) }
          (in = in)
        }
        e1RstSink.in <-- sr
      }

      // ================= E2 MCU Domain =================
      val e2Clk = generator(fanClkDef)(using name = "e2_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = outward(ClockProtocol).derive(in)(Right(_))
        val o5 = outward(ClockProtocol).derive(in)(Right(_))
        val o6 = outward(ClockProtocol).derive(in)(Right(_))
        parameters { edge => edge(in).frequencyHz.toRight("E2 clk").map(DitDahFanoutClkParameter(_, 7)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }
      val e2Rst = generator(fanRstDef)(using name = "e2_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        val o4 = outward(ResetProtocol).derive(in)(Right(_))
        val o5 = outward(ResetProtocol).derive(in)(Right(_))
        val o6 = outward(ResetProtocol).derive(in)(Right(_))
        parameters { edge => val r = edge(in); Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, 7)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }
      val e2Tb = generator(timebaseDef)(using name = "e2_timebase") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val pulse = outward(PulseProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), PulseProtocol.Facts(cf, rf, e2Cfg.timebaseHz)))
            case _ => Left("E2 timebase")
        }
        parameters { edge => Right(DitDahSocTimebaseParameter(edge(pulse).clockHz.getOrElse(clockHz), edge(pulse).targetHz, enableFormalLayers)) }
        (clock = clock, reset = reset, pulse = pulse)
      }
      val e2Cpu = generator(e2CpuDef)(using name = "e2_cpu") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = outward(Axi4LiteProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(liteShape, Axi4LiteProtocol.MasterFacts(cf, rf)))
            case _ => Left("E2 AXI4-Lite")
        }
        val msip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val mtip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val meip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val timeValue = inward(TimeValueProtocol).fixed(Endpoint((), TimeValueProtocol.Facts(sysClk, sysRst)))
        val status = outward(SocStatusProtocol).derive(clock)(c => c.facts.toRight("E2 status").map(cf => Endpoint((), SocStatusProtocol.Facts(cf))))
        parameters { _ => Right(e2Cfg.coreParameter) }
        (clock = clock, reset = reset, axi = axi, msip = msip, mtip = mtip, meip = meip, timeValue = timeValue, status = status)
      }
      val e2Xbar = generator(xbar32Def)(using name = "e2_xbar") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val cpu = inward(Axi4LiteProtocol); val sram = outward(Axi4LiteProtocol); val clint = outward(Axi4LiteProtocol); val uart = outward(Axi4LiteProtocol)
        val sramP = sram.derive(cpu)(Axi4LiteProtocol.forwardMaster); val clintP = clint.derive(cpu)(Axi4LiteProtocol.forwardMaster); val uartP = uart.derive(cpu)(Axi4LiteProtocol.forwardMaster)
        val cpuP = cpu.derive((sramP, clintP, uartP)) { case (s, c, u) => Axi4LiteProtocol.mergeSlaveFacts(liteShape, sysClk, sysRst, Seq(s, c, u)) }
        parameters { edge => Right(DitDahAxiLiteXbar32Parameter(32, 32, edge(sramP).regions.head.copy(name = "sram"), edge(clintP).regions.head.copy(name = "clint"), edge(uartP).regions.head.copy(name = "uart"), enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, cpu = cpuP, sram = sramP, clint = clintP, uart = uartP)
      }
      val e2Sram = generator(sram32Def)(using name = "e2_sram") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4LiteProtocol).fixed(Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(e2Cfg.sramRegion))))
        parameters { _ => Right(DitDahAxiLiteSram32Parameter(e2Cfg.sramBytes, useVerilogMem = e2Cfg.useVerilogMem, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, axi = axi)
      }
      val e2Clint = generator(clint32Def)(using name = "e2_clint") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val timeTick = inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, e2Cfg.timebaseHz)))
        val axi = inward(Axi4LiteProtocol).fixed(Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(e2Cfg.clintRegion))))
        val msip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf))); case _ => Left("E2 msip") } }
        val mtip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf))); case _ => Left("E2 mtip") } }
        val timeValue = outward(TimeValueProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint((), TimeValueProtocol.Facts(cf, rf))); case _ => Left("E2 timeValue") } }
        parameters { _ => Right(DitDahClintTimer32Parameter(e2Cfg.clintRegion.base.toLong, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, timeTick = timeTick, axi = axi, msip = msip, mtip = mtip, timeValue = timeValue)
      }
      val e2Bridge = generator(l2aBridgeDef)(using name = "e2_uart_bridge") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val lite = inward(Axi4LiteProtocol); val axi = outward(Axi4Protocol)
        val axiP = axi.derive(lite)(l => l.facts.map(mf => Endpoint(mcuUartAxiShape, Axi4Protocol.MasterFacts(mf.clock, mf.reset, 1))).fold(Right(Endpoint.open(mcuUartAxiShape)))(Right(_)))
        val liteP = lite.derive(axiP)(a => a.facts.map(sf => Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sf.clock, sf.reset, sf.regions))).fold(Right(Endpoint.open(liteShape)))(Right(_)))
        parameters { _ => Right(DitDahAxiLiteToAxi4BridgeParameter(32, 32, a1AxiShape.addressBits, a1AxiShape.dataBits, a1AxiShape.idBits, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, lite = liteP, axi = axiP)
      }
      val e2Uart = generator(uartDef)(using name = "e2_uart2") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(mcuUartAxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(e2Cfg.uartRegion), 256)))
        val serial = outward(UartProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.DeviceFacts(cf, rf, baudRate, 16))); case _ => Left("E2 UART") } }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf))); case _ => Left("E2 UART IRQ") } }
        parameters { edge => val a = edge(axi); Right(DitDahA1Uart16550Parameter(a.addressBits, a.dataBits, a.idBits, edge(serial).clockHz.getOrElse(clockHz), edge(serial).baudRate, 2, enableFormalLayers)) }
        (clock = clock, reset = reset, axi = axi, serial = serial, irq = irq)
      }

      e2Clk.in <-- socClk.e2; e2Rst.in <-- socRst.e2
      e2Cpu.clock <-- e2Clk.o0; e2Xbar.clock <-- e2Clk.o1; e2Sram.clock <-- e2Clk.o2; e2Clint.clock <-- e2Clk.o3
      e2Bridge.clock <-- e2Clk.o4; e2Uart.clock <-- e2Clk.o5; e2Tb.clock <-- e2Clk.o6
      e2Cpu.reset <-- e2Rst.o0; e2Xbar.reset <-- e2Rst.o1; e2Sram.reset <-- e2Rst.o2; e2Clint.reset <-- e2Rst.o3
      e2Bridge.reset <-- e2Rst.o4; e2Uart.reset <-- e2Rst.o5; e2Tb.reset <-- e2Rst.o6
      e2Clint.timeTick <-- e2Tb.pulse
      e2Xbar.cpu <-- e2Cpu.axi; e2Sram.axi <-- e2Xbar.sram; e2Clint.axi <-- e2Xbar.clint
      e2Bridge.lite <-- e2Xbar.uart; e2Uart.axi <-- e2Bridge.axi
      e2Cpu.msip <-- e2Clint.msip; e2Cpu.mtip <-- e2Clint.mtip; e2Cpu.meip <-- e2Uart.irq
      e2Cpu.timeValue <-- e2Clint.timeValue

      // ================= Non-intrusive UART Capture Bridge Taps =================
      val e1Tee = generator(teeDef)(using name = "e1_uart_tee") {
        val in = inward(UartProtocol); val out = outward(UartProtocol).derive(in)(Right(_))
        val tap = outward(SerialRxProtocol).fixed(Endpoint((), SerialRxProtocol.Facts(sysClk, sysRst, baudRate)))
        val inP = in.derive(out)(Right(_))
        parameters { _ => Right(DitDahUartTeeParameter(baudRate)) }
        (in = inP, out = out, tap = tap)
      }
      val e2Tee = generator(teeDef)(using name = "e2_uart_tee") {
        val in = inward(UartProtocol); val out = outward(UartProtocol).derive(in)(Right(_))
        val tap = outward(SerialRxProtocol).fixed(Endpoint((), SerialRxProtocol.Facts(sysClk, sysRst, baudRate)))
        val inP = in.derive(out)(Right(_))
        parameters { _ => Right(DitDahUartTeeParameter(baudRate)) }
        (in = inP, out = out, tap = tap)
      }
      val e1Tap = generator(tapDef)(using name = "e1_uart_tap") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val serial = inward(SerialRxProtocol).fixed(Endpoint((), SerialRxProtocol.Facts(sysClk, sysRst, baudRate)))
        val out = outward(UartTapByteProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint((), UartTapByteProtocol.Facts(cf, rf))); case _ => Left("e1Tap") } }
        parameters { edge => Right(DitDahUartRxTapParameter(edge(clock).frequencyHz.getOrElse(clockHz), baudRate, enableFormalLayers)) }
        (clock = clock, reset = reset, serial = serial, out = out)
      }
      val e2Tap = generator(tapDef)(using name = "e2_uart_tap") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val serial = inward(SerialRxProtocol).fixed(Endpoint((), SerialRxProtocol.Facts(sysClk, sysRst, baudRate)))
        val out = outward(UartTapByteProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint((), UartTapByteProtocol.Facts(cf, rf))); case _ => Left("e2Tap") } }
        parameters { edge => Right(DitDahUartRxTapParameter(edge(clock).frequencyHz.getOrElse(clockHz), baudRate, enableFormalLayers)) }
        (clock = clock, reset = reset, serial = serial, out = out)
      }

      e1Tap.clock <-- socClk.bridge; e2Tap.clock <-- socClk.timebase
      e1Tap.reset <-- socRst.bridge; e2Tap.reset <-- socRst.timebase
      e1Tee.in <-- e1Uart.serial; e2Tee.in <-- e2Uart.serial
      e1Tap.serial <-- e1Tee.tap; e2Tap.serial <-- e2Tee.tap
      a1Ubridge.ch0 <-- e1Tap.out; a1Ubridge.ch1 <-- e2Tap.out

      // ================= Top-Level Boundaries =================
      val clockB = socClk.in.boundary(Endpoint((), sysClk))(using name = "clock")
      val resetB = socRst.in.boundary(Endpoint(rstShape, sysRst))(using name = "reset")
      val memB = a1Router.mem.boundary(
        Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, a1Cfg.memRegions, maxBurstLen = 256, supportsExclusive = cpuExclusive))
      )(using name = "mem")
      val uart0B = a1Uart.serial.boundary(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.PeerFacts(baudRate)))(using name = "uart0")
      val uart1B = e1Tee.out.boundary(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.PeerFacts(baudRate)))(using name = "uart1")
      val uart2B = e2Tee.out.boundary(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.PeerFacts(baudRate)))(using name = "uart2")
      val e1JtagB = (e1Cpu.jtag, jtagClkOpt) match
        case (Some(j), Some(jClk)) => Vector(j.boundary(Endpoint(JtagProtocol.Shape(5), JtagProtocol.ControllerFacts(jClk)))(using name = "e1Jtag"))
        case _ => Vector.empty
      val a1StatusB = a1Cpu.status.boundary(Endpoint((), SocStatusProtocol.Facts(sysClk)))(using name = "a1Status")
      val e1StatusB = e1Cpu.status.boundary(Endpoint(E1StatusProtocol.Shape(e1CpuParam.hasExtendedStatus), E1StatusProtocol.Facts(sysClk)))(using name = "e1Status")
      val e2StatusB = e2Cpu.status.boundary(Endpoint((), SocStatusProtocol.Facts(sysClk)))(using name = "e2Status")

      HeteroSocPorts(clockB, resetB, memB, uart0B, uart1B, uart2B, e1JtagB, a1StatusB, e1StatusB, e2StatusB)
    }

    val resolved = design.negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"HeteroA1E1E2Soc unresolved connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )

    val a1Regions = a1Cfg.memRegions ++ Vector(
      AddressRange("aclint", BigInt("02000000", 16), BigInt("00010000", 16)),
      a1Cfg.plicRegion,
      a1Cfg.uartRegion
    ) ++ a1Cfg.stressRegion.toVector ++ a1Cfg.ubridgeRegion.toVector

    val addrMap = ujson.Obj(
      "design" -> ujson.Str("hetero_a1_e1_e2"),
      "top_module" -> ujson.Str(topName),
      "isolation" -> ujson.Str("strict_per_domain_address_space"),
      "domains" -> ujson.Obj(
        "a1" -> ujson.Obj(
          "isa" -> ujson.Str("RV64GC"),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str(f"0x${a1Cfg.cpu.resetVector}%x"),
          "coherent_dma" -> ujson.Bool(a1Cfg.cpu.enableCoherentDmaPort),
          "chi_interconnect" -> ujson.Bool(a1Cfg.cpu.chiInterconnect),
          "chi_topology" -> ujson.Str(a1Cfg.cpu.chiTopology),
          "regions" -> writeJs(a1Regions)
        ),
        "e1" -> ujson.Obj(
          "isa" -> ujson.Str("RV32EC"),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str("0x00000000"),
          "regions" -> writeJs(Vector(e1Cfg.sramRegion, e1Cfg.clintRegion, e1Cfg.uartRegion))
        ),
        "e2" -> ujson.Obj(
          "isa" -> ujson.Str("RV32IMAC_Zba_Zbb_Zbs"),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str("0x00000000"),
          "regions" -> writeJs(Vector(e2Cfg.sramRegion, e2Cfg.clintRegion, e2Cfg.uartRegion))
        )
      )
    )
    val spec = ujson.Obj(
      "design" -> ujson.Str("hetero_a1_e1_e2"),
      "topModule" -> ujson.Str(topName),
      "topology" -> writeJs(resolved.spec),
      "domains" -> Export.domains(resolved),
      "edges" -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "generators" -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_))),
      "cpuParameter" -> writeJs(a1Cfg.cpu)
    )
    SocBuildResult("hetero_a1_e1_e2", topName, resolved, addrMap, spec, Some(a1Cfg.cpu))

  def buildMpw(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    ramBytes: BigInt = BigInt("00100000", 16),
    a1JtagIdcode: Long = 0xa1000001L,
    e1JtagIdcode: Long = 0xe1000001L,
    e2JtagIdcode: Long = 0xe2000001L,
    enableFormalLayers: Boolean = false
  ): SocBuildResult =
    val a1Cfg = AppA1Subsystem.mpw1hConfig(
      clockHz = clockHz,
      baudRate = baudRate,
      ramBytes = ramBytes,
      jtagIdcode = a1JtagIdcode,
      enableStressGen = true,
      enableUartBridge = true,
      exposeUbridgeTaps = true,
      enableFormalLayers = enableFormalLayers
    )
    val e1Cfg = McuE1Config(
      clockHz = clockHz,
      baudRate = baudRate,
      enableJtag = true,
      jtagIdcode = e1JtagIdcode,
      enableDft = true,
      enableWarmReset = true,
      enableBootStraps = true,
      enableNmi = true,
      enableAonClock = true,
      enableFormalLayers = enableFormalLayers
    )
    val e2Cfg = McuE2Config(
      clockHz = clockHz,
      baudRate = baudRate,
      enableDebug = true,
      enableJtag = true,
      jtagIdcode = Some(e2JtagIdcode),
      enableDft = true,
      enableWarmReset = true,
      enableBootStraps = true,
      enableNmi = true,
      enableAlwaysOnClock = true,
      enableCoreStatus = true,
      enableFormalLayers = enableFormalLayers
    )
    val topName = "DitDahSocHeteroA1E1E2"

    val design = wrapper(topName) {
      val sysClk = ClockDomain.Properties(frequencyHz = clockHz).declare
      val sysRst = ResetDomain.Properties(activeHigh = true, synchronous = true, clock = sysClk).declare
      val jtagClk = ClockDomain.Properties(frequencyHz = e1Cfg.jtagTckHz).declare
      val rstShape = ResetProtocol.Shape(activeHigh = true, synchronous = true)
      val a1AxiShape = Axi4Protocol.Shape(
        addressBits = a1Cfg.cpu.physicalAddressBits,
        dataBits = a1Cfg.cpu.axiDataBits,
        idBits = a1Cfg.cpu.axiIdBits
      )
      val liteShape = Axi4LiteProtocol.Shape(addressBits = 32, dataBits = 32)
      val mcuUartAxiShape = a1AxiShape
      val cpuBurstLen = math.max(1, 512 / a1Cfg.cpu.axiDataBits)
      val cpuExclusive = a1Cfg.cpu.enableA && !a1Cfg.cpu.clusterInterconnect
      val hartCount = a1Cfg.cpu.hartCount
      val hasSeip = a1Cfg.cpu.enableSupervisorExternalInterrupt

      val porRst = generator(fanRstDef)(using name = "por_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        parameters { edge => val r = edge(in); Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, 4)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3)
      }
      val warmRst = generator(fanRstDef)(using name = "warm_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        parameters { edge => val r = edge(in); Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, 4)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3)
      }
      val periphRstOr = generator(rstOrDef)(using name = "periph_rst_or") {
        val a = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val b = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val out = outward(ResetProtocol).derive(a)(Right(_))
        parameters { _ => Right(DitDahResetOrParameter()) }
        (a = a, b = b, out = out)
      }
      val socClk = generator(socClkDef)(using name = "soc_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val a1 = outward(ClockProtocol).derive(in)(Right(_))
        val e1 = outward(ClockProtocol).derive(in)(Right(_))
        val e2 = outward(ClockProtocol).derive(in)(Right(_))
        val bridge = outward(ClockProtocol).derive(in)(Right(_))
        val timebase = outward(ClockProtocol).derive(in)(Right(_))
        parameters { edge => edge(in).frequencyHz.toRight("SoC clk requires Hz").map(DitDahSocClkDistParameter(_)) }
        (in = in, a1 = a1, e1 = e1, e2 = e2, bridge = bridge, timebase = timebase)
      }
      val socRst = generator(socRstDef)(using name = "soc_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val a1 = outward(ResetProtocol).derive(in)(Right(_))
        val e1 = outward(ResetProtocol).derive(in)(Right(_))
        val e2 = outward(ResetProtocol).derive(in)(Right(_))
        val bridge = outward(ResetProtocol).derive(in)(Right(_))
        val timebase = outward(ResetProtocol).derive(in)(Right(_))
        parameters { edge => val r = edge(in); Right(DitDahSocRstDistParameter(r.activeHigh, r.synchronous, false)) }
        (in = in, a1 = a1, e1 = e1, e2 = e2, bridge = bridge, timebase = timebase)
      }
      val dftFan = generator(dftFanDef)(using name = "soc_dft_fanout") {
        val in = inward(SocDftProtocol).fixed(Endpoint((), ()))
        val o0 = outward(SocDftProtocol).fixed(Endpoint((), ()))
        val o1 = outward(SocDftProtocol).fixed(Endpoint((), ()))
        val o2 = outward(SocDftProtocol).fixed(Endpoint((), ()))
        parameters { _ => Right(DitDahSocDftFanoutParameter()) }
        (in = in, o0 = o0, o1 = o1, o2 = o2)
      }
      val bringupFan = generator(bringupFanDef)(using name = "soc_bringup_fanout") {
        val in = inward(SocBringupProtocol).fixed(Endpoint((), SocBringupProtocol.Facts(sysClk)))
        val o0 = outward(SocBringupProtocol).derive(in)(Right(_))
        val o1 = outward(SocBringupProtocol).derive(in)(Right(_))
        val o2 = outward(SocBringupProtocol).derive(in)(Right(_))
        val rtcSel0 = outward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, None)))
        val rtcSel1 = outward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, None)))
        val rtcSel2 = outward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, None)))
        parameters { _ => Right(DitDahSocBringupFanoutParameter()) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, rtcSel0 = rtcSel0, rtcSel1 = rtcSel1, rtcSel2 = rtcSel2)
      }
      val rtcFan = generator(pulseFanDef)(using name = "soc_rtc_fanout") {
        val in = inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, None)))
        val o0 = outward(PulseProtocol).derive(in)(Right(_))
        val o1 = outward(PulseProtocol).derive(in)(Right(_))
        val o2 = outward(PulseProtocol).derive(in)(Right(_))
        parameters { _ => Right(DitDahPulseFanout3Parameter()) }
        (in = in, o0 = o0, o1 = o1, o2 = o2)
      }

      periphRstOr.a <-- porRst.o3
      periphRstOr.b <-- warmRst.o3
      socRst.in <-- periphRstOr.out

      // ================= A1 Application Domain (MPW) =================
      val a1Clk = generator(fanClkDef)(using name = "a1_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = outward(ClockProtocol).derive(in)(Right(_))
        val o5 = outward(ClockProtocol).derive(in)(Right(_))
        val o6 = outward(ClockProtocol).derive(in)(Right(_))
        parameters { edge => edge(in).frequencyHz.toRight("A1 clk").map(DitDahFanoutClkParameter(_, 7)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }
      val a1Rst = generator(fanRstDef)(using name = "a1_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        val o4 = outward(ResetProtocol).derive(in)(Right(_))
        val o5 = outward(ResetProtocol).derive(in)(Right(_))
        parameters { edge => val r = edge(in); Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, 6)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5)
      }
      val a1Tb = generator(timebaseDef)(using name = "a1_timebase") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val extTick = Some(inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, None))))
        val extSel = Some(inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, None))))
        val pulse = outward(PulseProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), PulseProtocol.Facts(cf, rf, a1Cfg.timebaseHz)))
            case _ => Left("A1 timebase clock/reset")
        }
        parameters { edge => Right(DitDahSocTimebaseParameter(edge(pulse).clockHz.getOrElse(clockHz), edge(pulse).targetHz, enableFormalLayers, enableExtTick = true)) }
        (clock = clock, reset = reset, extTick = extTick, extSel = extSel, pulse = pulse)
      }
      val a1MpwParam = DitDahA1MpwCoreParameter(
        clockHz = clockHz,
        baudRate = baudRate,
        ramBytes = ramBytes.toLong,
        jtagIdcode = a1JtagIdcode,
        enableStressGen = true,
        enableUartBridge = true,
        enableFormalLayers = enableFormalLayers
      )
      val a1Cpu = generator(a1MpwCpuDef)(using name = "a1_cpu") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val aonClock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val warmReset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val timeTick = inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, a1Cfg.timebaseHz)))
        val meip = inward(InterruptProtocol).fixed(Endpoint(hartCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val seip = Option.when(hasSeip)(inward(InterruptProtocol).fixed(Endpoint(hartCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh)))))
        val axi = outward(Axi4Protocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(a1AxiShape, Axi4Protocol.MasterFacts(cf, rf, maxBurstLen = cpuBurstLen, supportsExclusive = cpuExclusive)))
            case _ => Left("A1 CPU AXI")
        }
        val dmaAxi = Some(inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, a1Cfg.memRegions, maxBurstLen = 16))))
        val jtag = inward(JtagProtocol).fixed(
          Endpoint(JtagProtocol.Shape(5), JtagProtocol.TargetFacts(tck = jtagClk, maxTckHz = Some(clockHz / 4L), idcode = a1JtagIdcode))
        )
        val dft = inward(SocDftProtocol).fixed(Endpoint((), ()))
        val bringup = inward(SocBringupProtocol).fixed(Endpoint((), SocBringupProtocol.Facts(sysClk)))
        val power = outward(SocPowerQChannelProtocol).derive(aonClock)(c => c.facts.toRight("A1 power").map(cf => Endpoint((), SocPowerQChannelProtocol.Facts(cf))))
        val status = outward(SocA1StatusProtocol).derive(aonClock)(c => c.facts.toRight("A1 status").map(cf => Endpoint((), SocA1StatusProtocol.Facts(cf))))
        parameters { _ => Right(a1MpwParam) }
        (clock = clock, aonClock = aonClock, reset = reset, warmReset = warmReset, timeTick = timeTick,
          meip = meip, seip = seip, axi = axi, dmaAxi = dmaAxi, jtag = jtag, dft = dft, bringup = bringup, power = power, status = status)
      }
      val a1Router = generator(a1RouterDef)(using name = "a1_router") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val cpu = inward(Axi4Protocol)
        val mem = outward(Axi4Protocol)
        val uart = outward(Axi4Protocol)
        val plic = outward(Axi4Protocol)
        val stress = Some(outward(Axi4Protocol))
        val ubridge = Some(outward(Axi4Protocol))
        val memPort = mem.derive(cpu)(Axi4Protocol.forwardMaster)
        val uartPort = uart.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false))))
        val plicPort = plic.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false))))
        val stressPort = stress.map(_.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false)))))
        val ubridgePort = ubridge.map(_.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false)))))
        val clintRegs = a1Cfg.cpu.localInterruptBase.map(b => AddressRange("clint", b, DitDahA1SynthekeFpga.defaultClintSize)).toVector
        val cpuPort = cpu.derive((memPort, uartPort, plicPort, stressPort.get, ubridgePort.get)) { case (m, u, p, s, b) =>
          Axi4Protocol.mergeSlaveFacts(a1AxiShape, sysClk, sysRst, Seq(m, u, p, s, b), clintRegs)
        }
        parameters { edge =>
          val c = edge(cpuPort)
          Right(DitDahA1SocAxiRouterParameter(
            addressBits = c.addressBits, dataBits = c.dataBits, idBits = c.idBits,
            uartRegion = edge(uartPort).regions.head, plicRegion = edge(plicPort).regions.head,
            stressRegion = Some(edge(stressPort.get).regions.head), ubridgeRegion = Some(edge(ubridgePort.get).regions.head),
            memRegions = edge(memPort).regions, enableFormalLayers = enableFormalLayers
          ))
        }
        (clock = clock, reset = reset, cpu = cpuPort, mem = memPort, uart = uartPort, plic = plicPort, stress = stressPort, ubridge = ubridgePort)
      }
      val a1Uart = generator(uartDef)(using name = "a1_uart0") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a1Cfg.uartRegion), maxBurstLen = 256)))
        val serial = outward(UartProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.DeviceFacts(cf, rf, baudRate, 16)))
            case _ => Left("A1 UART")
        }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A1 UART IRQ")
        }
        parameters { edge =>
          val a = edge(axi); val s = edge(serial)
          Right(DitDahA1Uart16550Parameter(a.addressBits, a.dataBits, a.idBits, s.clockHz.getOrElse(clockHz), s.baudRate, 2, enableFormalLayers))
        }
        (clock = clock, reset = reset, axi = axi, serial = serial, irq = irq)
      }
      val a1Plic = generator(a1PlicDef)(using name = "a1_plic") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a1Cfg.plicRegion), maxBurstLen = 256)))
        val uartIrq = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val stressIrq = Some(inward(InterruptProtocol).fixed(Endpoint(a1Cfg.stressIrqCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh)))))
        val meip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(hartCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("PLIC MEIP")
        }
        val seip = Option.when(hasSeip)(outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(hartCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("PLIC SEIP")
        })
        parameters { edge =>
          val a = edge(axi)
          Right(DitDahA1SynthekePlicParameter(a.addressBits, a.dataBits, a.idBits, hartCount, hasSeip, a.regions.head.base, a1Cfg.cpu.plicSources, a1Cfg.cpu.plicPriorityBits, a1Cfg.stressIrqCount, enableFormalLayers))
        }
        (clock = clock, reset = reset, axi = axi, uartIrq = uartIrq, stressIrq = stressIrq, meip = meip, seip = seip)
      }
      val a1Stress = generator(a1StressDef)(using name = "a1_stress_gen") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val ctrl = inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a1Cfg.stressRegion.get), maxBurstLen = 256)))
        val dma = outward(Axi4Protocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(a1AxiShape, Axi4Protocol.MasterFacts(cf, rf, maxBurstLen = 16)))
            case _ => Left("StressGen DMA")
        }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(a1Cfg.stressIrqCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("StressGen IRQ")
        }
        parameters { edge =>
          val c = edge(ctrl); val d = edge(dma)
          Right(DitDahA1StressGenParameter(c.addressBits, c.dataBits, c.idBits, d.dataBits, d.idBits, edge(irq).lines, math.max(1, a1Cfg.cpu.dmaMaxOutstanding), enableFormalLayers = enableFormalLayers))
        }
        (clock = clock, reset = reset, ctrl = ctrl, dma = dma, irq = irq)
      }
      val a1Ubridge = generator(ubridgeDef)(using name = "a1_uart_bridge") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a1Cfg.ubridgeRegion.get), maxBurstLen = 256)))
        val ch0 = inward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
        val ch1 = inward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
        parameters { edge =>
          val a = edge(axi)
          Right(DitDahUartBridgeParameter(a.addressBits, a.dataBits, a.idBits, a1Cfg.ubridgeRegion.get.base.toLong, enableFormalLayers = enableFormalLayers))
        }
        (clock = clock, reset = reset, axi = axi, ch0 = ch0, ch1 = ch1)
      }

      a1Clk.in <-- socClk.a1; a1Rst.in <-- socRst.a1
      a1Cpu.aonClock <-- a1Clk.o0; a1Router.clock <-- a1Clk.o1; a1Uart.clock <-- a1Clk.o2; a1Plic.clock <-- a1Clk.o3
      a1Tb.clock <-- a1Clk.o4; a1Stress.clock <-- a1Clk.o5; a1Ubridge.clock <-- a1Clk.o6
      a1Cpu.reset <-- porRst.o0; a1Cpu.warmReset <-- warmRst.o0
      a1Router.reset <-- a1Rst.o0; a1Uart.reset <-- a1Rst.o1; a1Plic.reset <-- a1Rst.o2
      a1Tb.reset <-- a1Rst.o3; a1Stress.reset <-- a1Rst.o4; a1Ubridge.reset <-- a1Rst.o5
      a1Tb.extTick.get <-- rtcFan.o0; a1Tb.extSel.get <-- bringupFan.rtcSel0
      a1Cpu.dft <-- dftFan.o0; a1Cpu.bringup <-- bringupFan.o0
      a1Cpu.timeTick <-- a1Tb.pulse
      a1Router.cpu <-- a1Cpu.axi
      a1Uart.axi <-- a1Router.uart
      a1Plic.axi <-- a1Router.plic
      a1Stress.ctrl <-- a1Router.stress.get
      a1Cpu.dmaAxi.get <-- a1Stress.dma
      a1Ubridge.axi <-- a1Router.ubridge.get
      a1Plic.uartIrq <-- a1Uart.irq
      a1Plic.stressIrq.get <-- a1Stress.irq
      a1Cpu.meip <-- a1Plic.meip
      for sIn <- a1Cpu.seip; sOut <- a1Plic.seip do sIn <-- sOut

      // ================= E1 MCU Domain (MPW) =================
      val e1MpwParam = DitDahE1MpwCoreParameter(
        jtagIdcode = e1JtagIdcode,
        enableC = e1Cfg.enableC,
        enableZifencei = e1Cfg.enableZifencei,
        enableZmmul = e1Cfg.enableZmmul,
        enableZba = e1Cfg.enableZba,
        enableFormalLayers = enableFormalLayers
      )
      val e1Clk = generator(fanClkDef)(using name = "e1_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = outward(ClockProtocol).derive(in)(Right(_))
        val o5 = outward(ClockProtocol).derive(in)(Right(_))
        val o6 = outward(ClockProtocol).derive(in)(Right(_))
        parameters { edge => edge(in).frequencyHz.toRight("E1 clk").map(DitDahFanoutClkParameter(_, 7)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }
      val e1Rst = generator(fanRstDef)(using name = "e1_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        val o4 = outward(ResetProtocol).derive(in)(Right(_))
        val o5 = outward(ResetProtocol).derive(in)(Right(_))
        parameters { edge => val r = edge(in); Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, 6)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5)
      }
      val e1Tb = generator(timebaseDef)(using name = "e1_timebase") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val extTick = Some(inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, None))))
        val extSel = Some(inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, None))))
        val pulse = outward(PulseProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), PulseProtocol.Facts(cf, rf, e1Cfg.timebaseHz)))
            case _ => Left("E1 timebase")
        }
        parameters { edge => Right(DitDahSocTimebaseParameter(edge(pulse).clockHz.getOrElse(clockHz), edge(pulse).targetHz, enableFormalLayers, enableExtTick = true)) }
        (clock = clock, reset = reset, extTick = extTick, extSel = extSel, pulse = pulse)
      }
      val e1Cpu = generator(e1MpwCpuDef)(using name = "e1_cpu") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val aonClock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val warmReset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = outward(Axi4LiteProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(liteShape, Axi4LiteProtocol.MasterFacts(cf, rf)))
            case _ => Left("E1 AXI4-Lite")
        }
        val msip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val mtip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val meip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val jtag = inward(JtagProtocol).fixed(
          Endpoint(JtagProtocol.Shape(5), JtagProtocol.TargetFacts(tck = jtagClk, maxTckHz = Some(clockHz / 4L), idcode = e1JtagIdcode))
        )
        val dft = inward(SocDftProtocol).fixed(Endpoint((), ()))
        val bringup = inward(SocBringupProtocol).fixed(Endpoint((), SocBringupProtocol.Facts(sysClk)))
        val status = outward(SocE1MpwStatusProtocol).derive(aonClock)(c => c.facts.toRight("E1 status").map(cf => Endpoint((), SocE1MpwStatusProtocol.Facts(cf))))
        parameters { _ => Right(e1MpwParam) }
        (clock = clock, aonClock = aonClock, reset = reset, warmReset = warmReset, axi = axi,
          msip = msip, mtip = mtip, meip = meip, jtag = jtag, dft = dft, bringup = bringup, status = status)
      }
      val e1Xbar = generator(xbar32Def)(using name = "e1_xbar") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val cpu = inward(Axi4LiteProtocol); val sram = outward(Axi4LiteProtocol); val clint = outward(Axi4LiteProtocol); val uart = outward(Axi4LiteProtocol)
        val sramP = sram.derive(cpu)(Axi4LiteProtocol.forwardMaster); val clintP = clint.derive(cpu)(Axi4LiteProtocol.forwardMaster); val uartP = uart.derive(cpu)(Axi4LiteProtocol.forwardMaster)
        val cpuP = cpu.derive((sramP, clintP, uartP)) { case (s, c, u) => Axi4LiteProtocol.mergeSlaveFacts(liteShape, sysClk, sysRst, Seq(s, c, u)) }
        parameters { edge => Right(DitDahAxiLiteXbar32Parameter(32, 32, edge(sramP).regions.head.copy(name = "sram"), edge(clintP).regions.head.copy(name = "clint"), edge(uartP).regions.head.copy(name = "uart"), enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, cpu = cpuP, sram = sramP, clint = clintP, uart = uartP)
      }
      val e1Sram = generator(sram32Def)(using name = "e1_sram") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4LiteProtocol).fixed(Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(e1Cfg.sramRegion))))
        parameters { _ => Right(DitDahAxiLiteSram32Parameter(e1Cfg.sramBytes, useVerilogMem = e1Cfg.useVerilogMem, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, axi = axi)
      }
      val e1Clint = generator(clint32Def)(using name = "e1_clint") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val timeTick = inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, e1Cfg.timebaseHz)))
        val axi = inward(Axi4LiteProtocol).fixed(Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(e1Cfg.clintRegion))))
        val msip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf))); case _ => Left("E1 msip") } }
        val mtip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf))); case _ => Left("E1 mtip") } }
        val timeValue = outward(TimeValueProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint((), TimeValueProtocol.Facts(cf, rf))); case _ => Left("E1 timeValue") } }
        parameters { _ => Right(DitDahClintTimer32Parameter(e1Cfg.clintRegion.base.toLong, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, timeTick = timeTick, axi = axi, msip = msip, mtip = mtip, timeValue = timeValue)
      }
      val e1TimeSink = generator(timeSinkDef)(using name = "e1_time_sink") {
        val in = inward(TimeValueProtocol).fixed(Endpoint((), TimeValueProtocol.Facts(sysClk, sysRst)))
        parameters { _ => Right(DitDahTimeValueSinkParameter()) }
        (in = in)
      }
      val e1Bridge = generator(l2aBridgeDef)(using name = "e1_uart_bridge") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val lite = inward(Axi4LiteProtocol); val axi = outward(Axi4Protocol)
        val axiP = axi.derive(lite)(l => l.facts.map(mf => Endpoint(mcuUartAxiShape, Axi4Protocol.MasterFacts(mf.clock, mf.reset, 1))).fold(Right(Endpoint.open(mcuUartAxiShape)))(Right(_)))
        val liteP = lite.derive(axiP)(a => a.facts.map(sf => Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sf.clock, sf.reset, sf.regions))).fold(Right(Endpoint.open(liteShape)))(Right(_)))
        parameters { _ => Right(DitDahAxiLiteToAxi4BridgeParameter(32, 32, a1AxiShape.addressBits, a1AxiShape.dataBits, a1AxiShape.idBits, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, lite = liteP, axi = axiP)
      }
      val e1Uart = generator(uartDef)(using name = "e1_uart1") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(mcuUartAxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(e1Cfg.uartRegion), 256)))
        val serial = outward(UartProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.DeviceFacts(cf, rf, baudRate, 16))); case _ => Left("E1 UART") } }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf))); case _ => Left("E1 UART IRQ") } }
        parameters { edge => val a = edge(axi); Right(DitDahA1Uart16550Parameter(a.addressBits, a.dataBits, a.idBits, edge(serial).clockHz.getOrElse(clockHz), edge(serial).baudRate, 2, enableFormalLayers)) }
        (clock = clock, reset = reset, axi = axi, serial = serial, irq = irq)
      }

      e1Clk.in <-- socClk.e1; e1Rst.in <-- socRst.e1
      e1Cpu.aonClock <-- e1Clk.o0; e1Xbar.clock <-- e1Clk.o1; e1Sram.clock <-- e1Clk.o2; e1Clint.clock <-- e1Clk.o3
      e1Bridge.clock <-- e1Clk.o4; e1Uart.clock <-- e1Clk.o5; e1Tb.clock <-- e1Clk.o6
      e1Cpu.reset <-- porRst.o1; e1Cpu.warmReset <-- warmRst.o1
      e1Xbar.reset <-- e1Rst.o0; e1Sram.reset <-- e1Rst.o1; e1Clint.reset <-- e1Rst.o2
      e1Bridge.reset <-- e1Rst.o3; e1Uart.reset <-- e1Rst.o4; e1Tb.reset <-- e1Rst.o5
      e1Tb.extTick.get <-- rtcFan.o1; e1Tb.extSel.get <-- bringupFan.rtcSel1
      e1Cpu.dft <-- dftFan.o1; e1Cpu.bringup <-- bringupFan.o1
      e1Clint.timeTick <-- e1Tb.pulse
      e1Xbar.cpu <-- e1Cpu.axi; e1Sram.axi <-- e1Xbar.sram; e1Clint.axi <-- e1Xbar.clint
      e1Bridge.lite <-- e1Xbar.uart; e1Uart.axi <-- e1Bridge.axi
      e1Cpu.msip <-- e1Clint.msip; e1Cpu.mtip <-- e1Clint.mtip; e1Cpu.meip <-- e1Uart.irq
      e1TimeSink.in <-- e1Clint.timeValue

      // ================= E2 MCU Domain (MPW) =================
      val e2Clk = generator(fanClkDef)(using name = "e2_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = outward(ClockProtocol).derive(in)(Right(_))
        val o5 = outward(ClockProtocol).derive(in)(Right(_))
        val o6 = outward(ClockProtocol).derive(in)(Right(_))
        parameters { edge => edge(in).frequencyHz.toRight("E2 clk").map(DitDahFanoutClkParameter(_, 7)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }
      val e2Rst = generator(fanRstDef)(using name = "e2_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        val o4 = outward(ResetProtocol).derive(in)(Right(_))
        val o5 = outward(ResetProtocol).derive(in)(Right(_))
        parameters { edge => val r = edge(in); Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, 6)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5)
      }
      val e2Tb = generator(timebaseDef)(using name = "e2_timebase") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val extTick = Some(inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, None))))
        val extSel = Some(inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, None))))
        val pulse = outward(PulseProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), PulseProtocol.Facts(cf, rf, e2Cfg.timebaseHz)))
            case _ => Left("E2 timebase")
        }
        parameters { edge => Right(DitDahSocTimebaseParameter(edge(pulse).clockHz.getOrElse(clockHz), edge(pulse).targetHz, enableFormalLayers, enableExtTick = true)) }
        (clock = clock, reset = reset, extTick = extTick, extSel = extSel, pulse = pulse)
      }
      val e2Cpu = generator(e2CpuDef)(using name = "e2_cpu") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val aonClock = Some(inward(ClockProtocol).fixed(Endpoint((), sysClk)))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val warmReset = Some(inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst)))
        val axi = outward(Axi4LiteProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(liteShape, Axi4LiteProtocol.MasterFacts(cf, rf)))
            case _ => Left("E2 AXI4-Lite")
        }
        val msip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val mtip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val meip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val timeValue = inward(TimeValueProtocol).fixed(Endpoint((), TimeValueProtocol.Facts(sysClk, sysRst)))
        val jtag = Some(
          inward(JtagProtocol).fixed(
            Endpoint(JtagProtocol.Shape(5), JtagProtocol.TargetFacts(tck = jtagClk, maxTckHz = Some(clockHz / 4L), idcode = e2JtagIdcode))
          )
        )
        val dft = Some(inward(SocDftProtocol).fixed(Endpoint((), ())))
        val bringup = Some(inward(SocBringupProtocol).fixed(Endpoint((), SocBringupProtocol.Facts(sysClk))))
        val status = outward(SocE2MpwStatusProtocol).derive(clock)(c => c.facts.toRight("E2 status").map(cf => Endpoint((), SocE2MpwStatusProtocol.Facts(cf))))
        parameters { _ => Right(e2Cfg.coreParameter) }
        (clock = clock, aonClock = aonClock, reset = reset, warmReset = warmReset, axi = axi,
          msip = msip, mtip = mtip, meip = meip, timeValue = timeValue, jtag = jtag, dft = dft, bringup = bringup, status = status)
      }
      val e2Xbar = generator(xbar32Def)(using name = "e2_xbar") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val cpu = inward(Axi4LiteProtocol); val sram = outward(Axi4LiteProtocol); val clint = outward(Axi4LiteProtocol); val uart = outward(Axi4LiteProtocol)
        val sramP = sram.derive(cpu)(Axi4LiteProtocol.forwardMaster); val clintP = clint.derive(cpu)(Axi4LiteProtocol.forwardMaster); val uartP = uart.derive(cpu)(Axi4LiteProtocol.forwardMaster)
        val cpuP = cpu.derive((sramP, clintP, uartP)) { case (s, c, u) => Axi4LiteProtocol.mergeSlaveFacts(liteShape, sysClk, sysRst, Seq(s, c, u)) }
        parameters { edge => Right(DitDahAxiLiteXbar32Parameter(32, 32, edge(sramP).regions.head.copy(name = "sram"), edge(clintP).regions.head.copy(name = "clint"), edge(uartP).regions.head.copy(name = "uart"), enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, cpu = cpuP, sram = sramP, clint = clintP, uart = uartP)
      }
      val e2Sram = generator(sram32Def)(using name = "e2_sram") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4LiteProtocol).fixed(Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(e2Cfg.sramRegion))))
        parameters { _ => Right(DitDahAxiLiteSram32Parameter(e2Cfg.sramBytes, useVerilogMem = e2Cfg.useVerilogMem, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, axi = axi)
      }
      val e2Clint = generator(clint32Def)(using name = "e2_clint") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val timeTick = inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, e2Cfg.timebaseHz)))
        val axi = inward(Axi4LiteProtocol).fixed(Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(e2Cfg.clintRegion))))
        val msip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf))); case _ => Left("E2 msip") } }
        val mtip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf))); case _ => Left("E2 mtip") } }
        val timeValue = outward(TimeValueProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint((), TimeValueProtocol.Facts(cf, rf))); case _ => Left("E2 timeValue") } }
        parameters { _ => Right(DitDahClintTimer32Parameter(e2Cfg.clintRegion.base.toLong, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, timeTick = timeTick, axi = axi, msip = msip, mtip = mtip, timeValue = timeValue)
      }
      val e2Bridge = generator(l2aBridgeDef)(using name = "e2_uart_bridge") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val lite = inward(Axi4LiteProtocol); val axi = outward(Axi4Protocol)
        val axiP = axi.derive(lite)(l => l.facts.map(mf => Endpoint(mcuUartAxiShape, Axi4Protocol.MasterFacts(mf.clock, mf.reset, 1))).fold(Right(Endpoint.open(mcuUartAxiShape)))(Right(_)))
        val liteP = lite.derive(axiP)(a => a.facts.map(sf => Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sf.clock, sf.reset, sf.regions))).fold(Right(Endpoint.open(liteShape)))(Right(_)))
        parameters { _ => Right(DitDahAxiLiteToAxi4BridgeParameter(32, 32, a1AxiShape.addressBits, a1AxiShape.dataBits, a1AxiShape.idBits, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, lite = liteP, axi = axiP)
      }
      val e2Uart = generator(uartDef)(using name = "e2_uart2") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(mcuUartAxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(e2Cfg.uartRegion), 256)))
        val serial = outward(UartProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.DeviceFacts(cf, rf, baudRate, 16))); case _ => Left("E2 UART") } }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf))); case _ => Left("E2 UART IRQ") } }
        parameters { edge => val a = edge(axi); Right(DitDahA1Uart16550Parameter(a.addressBits, a.dataBits, a.idBits, edge(serial).clockHz.getOrElse(clockHz), edge(serial).baudRate, 2, enableFormalLayers)) }
        (clock = clock, reset = reset, axi = axi, serial = serial, irq = irq)
      }

      e2Clk.in <-- socClk.e2; e2Rst.in <-- socRst.e2
      e2Cpu.aonClock.get <-- e2Clk.o0; e2Xbar.clock <-- e2Clk.o1; e2Sram.clock <-- e2Clk.o2; e2Clint.clock <-- e2Clk.o3
      e2Bridge.clock <-- e2Clk.o4; e2Uart.clock <-- e2Clk.o5; e2Tb.clock <-- e2Clk.o6
      e2Cpu.reset <-- porRst.o2; e2Cpu.warmReset.get <-- warmRst.o2
      e2Xbar.reset <-- e2Rst.o0; e2Sram.reset <-- e2Rst.o1; e2Clint.reset <-- e2Rst.o2
      e2Bridge.reset <-- e2Rst.o3; e2Uart.reset <-- e2Rst.o4; e2Tb.reset <-- e2Rst.o5
      e2Tb.extTick.get <-- rtcFan.o2; e2Tb.extSel.get <-- bringupFan.rtcSel2
      e2Cpu.dft.get <-- dftFan.o2; e2Cpu.bringup.get <-- bringupFan.o2
      e2Clint.timeTick <-- e2Tb.pulse
      e2Xbar.cpu <-- e2Cpu.axi; e2Sram.axi <-- e2Xbar.sram; e2Clint.axi <-- e2Xbar.clint
      e2Bridge.lite <-- e2Xbar.uart; e2Uart.axi <-- e2Bridge.axi
      e2Cpu.msip <-- e2Clint.msip; e2Cpu.mtip <-- e2Clint.mtip; e2Cpu.meip <-- e2Uart.irq
      e2Cpu.timeValue <-- e2Clint.timeValue

      // ================= Non-intrusive UART Capture Bridge Taps =================
      val e1Tee = generator(teeDef)(using name = "e1_uart_tee") {
        val in = inward(UartProtocol); val out = outward(UartProtocol).derive(in)(Right(_))
        val tap = outward(SerialRxProtocol).fixed(Endpoint((), SerialRxProtocol.Facts(sysClk, sysRst, baudRate)))
        val inP = in.derive(out)(Right(_))
        parameters { _ => Right(DitDahUartTeeParameter(baudRate)) }
        (in = inP, out = out, tap = tap)
      }
      val e2Tee = generator(teeDef)(using name = "e2_uart_tee") {
        val in = inward(UartProtocol); val out = outward(UartProtocol).derive(in)(Right(_))
        val tap = outward(SerialRxProtocol).fixed(Endpoint((), SerialRxProtocol.Facts(sysClk, sysRst, baudRate)))
        val inP = in.derive(out)(Right(_))
        parameters { _ => Right(DitDahUartTeeParameter(baudRate)) }
        (in = inP, out = out, tap = tap)
      }
      val e1Tap = generator(tapDef)(using name = "e1_uart_tap") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val serial = inward(SerialRxProtocol).fixed(Endpoint((), SerialRxProtocol.Facts(sysClk, sysRst, baudRate)))
        val out = outward(UartTapByteProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint((), UartTapByteProtocol.Facts(cf, rf))); case _ => Left("e1Tap") } }
        parameters { edge => Right(DitDahUartRxTapParameter(edge(clock).frequencyHz.getOrElse(clockHz), baudRate, enableFormalLayers)) }
        (clock = clock, reset = reset, serial = serial, out = out)
      }
      val e2Tap = generator(tapDef)(using name = "e2_uart_tap") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val serial = inward(SerialRxProtocol).fixed(Endpoint((), SerialRxProtocol.Facts(sysClk, sysRst, baudRate)))
        val out = outward(UartTapByteProtocol).derive((clock, reset)) { case (c, r) => (c.facts, r.facts) match { case (Some(cf), Some(rf)) => Right(Endpoint((), UartTapByteProtocol.Facts(cf, rf))); case _ => Left("e2Tap") } }
        parameters { edge => Right(DitDahUartRxTapParameter(edge(clock).frequencyHz.getOrElse(clockHz), baudRate, enableFormalLayers)) }
        (clock = clock, reset = reset, serial = serial, out = out)
      }

      e1Tap.clock <-- socClk.bridge; e2Tap.clock <-- socClk.timebase
      e1Tap.reset <-- socRst.bridge; e2Tap.reset <-- socRst.timebase
      e1Tee.in <-- e1Uart.serial; e2Tee.in <-- e2Uart.serial
      e1Tap.serial <-- e1Tee.tap; e2Tap.serial <-- e2Tee.tap
      a1Ubridge.ch0 <-- e1Tap.out; a1Ubridge.ch1 <-- e2Tap.out

      // ================= Top-Level MPW Boundaries =================
      val clockB = socClk.in.boundary(Endpoint((), sysClk))(using name = "clock")
      val a1ClockB = a1Cpu.clock.boundary(Endpoint((), sysClk))(using name = "a1Clock")
      val e1ClockB = e1Cpu.clock.boundary(Endpoint((), sysClk))(using name = "e1Clock")
      val e2ClockB = e2Cpu.clock.boundary(Endpoint((), sysClk))(using name = "e2Clock")
      val resetB = porRst.in.boundary(Endpoint(rstShape, sysRst))(using name = "reset")
      val warmResetB = warmRst.in.boundary(Endpoint(rstShape, sysRst))(using name = "warmReset")
      val rtcTickB = rtcFan.in.boundary(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, None)))(using name = "rtcTick")
      val dftB = dftFan.in.boundary(Endpoint((), ()))(using name = "dft")
      val bringupB = bringupFan.in.boundary(Endpoint((), SocBringupProtocol.Facts(sysClk)))(using name = "bringup")
      val a1PowerB = a1Cpu.power.boundary(Endpoint((), SocPowerQChannelProtocol.Facts(sysClk)))(using name = "a1Power")
      val memB = a1Router.mem.boundary(
        Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, a1Cfg.memRegions, maxBurstLen = 256, supportsExclusive = cpuExclusive))
      )(using name = "mem")
      val uart0B = a1Uart.serial.boundary(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.PeerFacts(baudRate)))(using name = "uart0")
      val uart1B = e1Tee.out.boundary(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.PeerFacts(baudRate)))(using name = "uart1")
      val uart2B = e2Tee.out.boundary(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.PeerFacts(baudRate)))(using name = "uart2")
      val a1JtagB = a1Cpu.jtag.boundary(Endpoint(JtagProtocol.Shape(5), JtagProtocol.ControllerFacts(jtagClk)))(using name = "a1Jtag")
      val e1JtagB = e1Cpu.jtag.boundary(Endpoint(JtagProtocol.Shape(5), JtagProtocol.ControllerFacts(jtagClk)))(using name = "e1Jtag")
      val e2JtagB = e2Cpu.jtag.get.boundary(Endpoint(JtagProtocol.Shape(5), JtagProtocol.ControllerFacts(jtagClk)))(using name = "e2Jtag")
      val a1StatusB = a1Cpu.status.boundary(Endpoint((), SocA1StatusProtocol.Facts(sysClk)))(using name = "a1Status")
      val e1StatusB = e1Cpu.status.boundary(Endpoint((), SocE1MpwStatusProtocol.Facts(sysClk)))(using name = "e1Status")
      val e2StatusB = e2Cpu.status.boundary(Endpoint((), SocE2MpwStatusProtocol.Facts(sysClk)))(using name = "e2Status")

      HeteroMpwSocPorts(
        clockB, a1ClockB, e1ClockB, e2ClockB,
        resetB, warmResetB, rtcTickB, dftB, bringupB, a1PowerB,
        memB, uart0B, uart1B, uart2B,
        a1JtagB, e1JtagB, e2JtagB,
        a1StatusB, e1StatusB, e2StatusB
      )
    }

    val resolved = design.negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"HeteroMpwSoc unresolved connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )

    val a1Regions = a1Cfg.memRegions ++ Vector(
      AddressRange("aclint", BigInt("02000000", 16), BigInt("00010000", 16)),
      a1Cfg.plicRegion,
      a1Cfg.uartRegion
    ) ++ a1Cfg.stressRegion.toVector ++ a1Cfg.ubridgeRegion.toVector

    val addrMap = ujson.Obj(
      "design" -> ujson.Str("mpw_a1_e1_e2"),
      "top_module" -> ujson.Str(topName),
      "isolation" -> ujson.Str("strict_per_domain_address_space"),
      "jtag_chain" -> ujson.Arr(
        ujson.Obj("core" -> "a1", "ir_length" -> 5, "idcode" -> ujson.Str(f"0x$a1JtagIdcode%08x")),
        ujson.Obj("core" -> "e1", "ir_length" -> 5, "idcode" -> ujson.Str(f"0x$e1JtagIdcode%08x")),
        ujson.Obj("core" -> "e2", "ir_length" -> 5, "idcode" -> ujson.Str(f"0x$e2JtagIdcode%08x"))
      ),
      "domains" -> ujson.Obj(
        "a1" -> ujson.Obj(
          "isa" -> ujson.Str("RV64GC"),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str(f"0x${a1Cfg.cpu.resetVector}%x"),
          "coherent_dma" -> ujson.Bool(a1Cfg.cpu.enableCoherentDmaPort),
          "jtag_idcode" -> ujson.Str(f"0x$a1JtagIdcode%08x"),
          "regions" -> writeJs(a1Regions)
        ),
        "e1" -> ujson.Obj(
          "isa" -> ujson.Str("RV32EC"),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str("0x00000000"),
          "jtag_idcode" -> ujson.Str(f"0x$e1JtagIdcode%08x"),
          "regions" -> writeJs(Vector(e1Cfg.sramRegion, e1Cfg.clintRegion, e1Cfg.uartRegion))
        ),
        "e2" -> ujson.Obj(
          "isa" -> ujson.Str("RV32IMAC_Zba_Zbb_Zbs"),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str("0x00000000"),
          "jtag_idcode" -> ujson.Str(f"0x$e2JtagIdcode%08x"),
          "regions" -> writeJs(Vector(e2Cfg.sramRegion, e2Cfg.clintRegion, e2Cfg.uartRegion))
        )
      )
    )
    val spec = ujson.Obj(
      "design" -> ujson.Str("mpw_a1_e1_e2"),
      "topModule" -> ujson.Str(topName),
      "topology" -> writeJs(resolved.spec),
      "domains" -> Export.domains(resolved),
      "edges" -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "generators" -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_))),
      "cpuParameter" -> writeJs(a1Cfg.cpu)
    )
    SocBuildResult("mpw_a1_e1_e2", topName, resolved, addrMap, spec, Some(a1Cfg.cpu))

object Vu13p4hRvvStressSoc:
  def build(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    ramBytes: BigInt = BigInt("02800000", 16),
    enableFormalLayers: Boolean = false,
    chiInterconnect: Boolean = false,
    chiTopology: String = "Crossbar",
    chiPipelineStages: Int = 1,
    chiLCreditDepth: Int = 4
  ): SocBuildResult =
    val cfg = AppA1Subsystem.vu13p4hStressConfig(
      clockHz = clockHz,
      baudRate = baudRate,
      ramBytes = ramBytes,
      enableFormalLayers = enableFormalLayers,
      chiInterconnect = chiInterconnect,
      chiTopology = chiTopology,
      chiPipelineStages = chiPipelineStages,
      chiLCreditDepth = chiLCreditDepth
    )
    val resolved = AppA1Subsystem.build(cfg).negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"Vu13p4hRvvStressSoc unresolved connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )

    val a1Regions = cfg.memRegions ++ Vector(
      AddressRange("aclint", BigInt("02000000", 16), BigInt("00010000", 16)),
      cfg.plicRegion,
      cfg.uartRegion
    ) ++ cfg.stressRegion.toVector

    val addrMap = ujson.Obj(
      "design" -> ujson.Str("vu13p_4h_rvv_stress"),
      "top_module" -> ujson.Str(cfg.moduleName),
      "domains" -> ujson.Obj(
        "a1" -> ujson.Obj(
          "isa" -> ujson.Str("RV64GCVH"),
          "harts" -> ujson.Num(cfg.cpu.hartCount),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str(f"0x${cfg.cpu.resetVector}%x"),
          "coherent_dma" -> ujson.Bool(cfg.cpu.enableCoherentDmaPort),
          "chi_interconnect" -> ujson.Bool(cfg.cpu.chiInterconnect),
          "chi_topology" -> ujson.Str(cfg.cpu.chiTopology),
          "regions" -> writeJs(a1Regions)
        )
      )
    )
    val spec = ujson.Obj(
      "design" -> ujson.Str("vu13p_4h_rvv_stress"),
      "topModule" -> ujson.Str(cfg.moduleName),
      "topology" -> writeJs(resolved.spec),
      "domains" -> Export.domains(resolved),
      "edges" -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "generators" -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_))),
      "cpuParameter" -> writeJs(cfg.cpu)
    )
    SocBuildResult("vu13p_4h_rvv_stress", cfg.moduleName, resolved, addrMap, spec, Some(cfg.cpu))

object ChiDualClusterAxi5Soc:
  def build(chiTopology: String = "Crossbar"): SocBuildResult =
    val topName = "DitDahSocChiDualClusterAxi5"
    val resolved = DitDahA1ChiExtSyntheke
      .buildDualClusterWrapper(moduleName = topName, chiTopology = chiTopology)
      .negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"ChiDualClusterAxi5Soc unresolved connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )
    val addrMap = ujson.Obj(
      "design" -> ujson.Str("chi_dual_cluster_axi5"),
      "top_module" -> ujson.Str(topName),
      "external_chi_modes" -> ujson.Arr(ujson.Str("ExposeCoherentPeer"), ujson.Str("ExposeRnf")),
      "chi_topology" -> ujson.Str(chiTopology),
      "external_axi5" -> ujson.Obj(
        "atomic_transactions" -> ujson.Bool(true),
        "wakeup" -> ujson.Bool(true),
        "poison" -> ujson.Bool(true)
      )
    )
    val spec = ujson.Obj(
      "design" -> ujson.Str("chi_dual_cluster_axi5"),
      "topModule" -> ujson.Str(topName),
      "topology" -> writeJs(resolved.spec),
      "domains" -> Export.domains(resolved),
      "edges" -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "generators" -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_)))
    )
    SocBuildResult("chi_dual_cluster_axi5", topName, resolved, addrMap, spec, None)

object ChiExtSnfAxi5Soc:
  def build(): SocBuildResult =
    val topName = "DitDahSocChiExtSnfAxi5"
    val resolved = DitDahA1ChiExtSyntheke
      .buildExtSnfWrapper(moduleName = topName)
      .negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"ChiExtSnfAxi5Soc unresolved connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )
    val addrMap = ujson.Obj(
      "design" -> ujson.Str("chi_ext_snf_axi5"),
      "top_module" -> ujson.Str(topName),
      "external_chi_modes" -> ujson.Arr(ujson.Str("ExposeSnf")),
      "external_axi5" -> ujson.Obj(
        "atomic_transactions" -> ujson.Bool(true),
        "wakeup" -> ujson.Bool(true),
        "poison" -> ujson.Bool(true)
      )
    )
    val spec = ujson.Obj(
      "design" -> ujson.Str("chi_ext_snf_axi5"),
      "topModule" -> ujson.Str(topName),
      "topology" -> writeJs(resolved.spec),
      "domains" -> Export.domains(resolved),
      "edges" -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "generators" -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_)))
    )
    SocBuildResult("chi_ext_snf_axi5", topName, resolved, addrMap, spec, None)
