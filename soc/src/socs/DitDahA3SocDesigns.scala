// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc

import com.vowstar.ditdah.a1.{
  DitDahA1Module,
  DitDahA1StressGen,
  DitDahA1StressGenParameter,
  DitDahA1SynthekeFpga,
  DitDahA1SynthekePlic,
  DitDahA1SynthekePlicParameter,
  DitDahA1Uart16550,
  DitDahA1Uart16550Parameter,
  given
}
import com.vowstar.ditdah.a3.given
import com.vowstar.ditdah.e1.DitDahE1Module
import com.vowstar.ditdah.protocol.*
import com.vowstar.ditdah.soc.ip.*
import com.vowstar.ditdah.soc.subsystems.*
import me.jiuyang.syntheke.*
import me.jiuyang.syntheke.zaozi.zaozi
import upickle.default.writeJs

final case class HeteroQuadSocPorts(
  clock: InwardBoundary[ClockProtocol.type],
  reset: InwardBoundary[ResetProtocol.type],
  mem: OutwardBoundary[Axi4Protocol.type],
  a3Mem: OutwardBoundary[Axi4Protocol.type],
  uart0: OutwardBoundary[UartProtocol.type],
  uart1: OutwardBoundary[UartProtocol.type],
  uart2: OutwardBoundary[UartProtocol.type],
  uart3: OutwardBoundary[UartProtocol.type],
  e1Jtag: Vector[InwardBoundary[JtagProtocol.type]],
  a3Status: OutwardBoundary[SocStatusProtocol.type],
  a1Status: OutwardBoundary[SocStatusProtocol.type],
  e1Status: OutwardBoundary[E1StatusProtocol.type],
  e2Status: OutwardBoundary[SocStatusProtocol.type]
)

object SingleA3Soc:
  def build(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    ramBytes: BigInt = BigInt("00400000", 16),
    enableFormalLayers: Boolean = false
  ): SocBuildResult =
    val cfg = AppA3Subsystem.sim1hConfig(
      clockHz = clockHz,
      baudRate = baudRate,
      ramBytes = ramBytes,
      uartName = "uart3",
      enableStressGen = true,
      enableUartBridge = true,
      enableFormalLayers = enableFormalLayers
    ).copy(moduleName = "DitDahSocSingleA3")

    val resolved = AppA3Subsystem.build(cfg).negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"SingleA3Soc unresolved connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )

    val a3Regions = cfg.memRegions ++ Vector(cfg.clintRegion, cfg.plicRegion, cfg.uartRegion) ++
      cfg.stressRegion.toVector ++ cfg.ubridgeRegion.toVector

    val addrMap = ujson.Obj(
      "design" -> ujson.Str("single_a3"),
      "top_module" -> ujson.Str(cfg.moduleName),
      "domains" -> ujson.Obj(
        "a3" -> ujson.Obj(
          "isa" -> ujson.Str("RVA23S64_Sv48_H_V128"),
          "harts" -> ujson.Num(cfg.cpu.hartCount),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str(f"0x${cfg.cpu.resetVector}%x"),
          "axi_data_bits" -> ujson.Num(cfg.cpu.axiDataBits),
          "vector_vlen" -> ujson.Num(cfg.cpu.vectorVlen),
          "regions" -> writeJs(a3Regions)
        )
      )
    )
    val spec = ujson.Obj(
      "design" -> ujson.Str("single_a3"),
      "topModule" -> ujson.Str(cfg.moduleName),
      "topology" -> writeJs(resolved.spec),
      "domains" -> Export.domains(resolved),
      "edges" -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "generators" -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_))),
      "cpuParameter" -> writeJs(cfg.cpu)
    )
    SocBuildResult("single_a3", cfg.moduleName, resolved, addrMap, spec, None, Some(cfg.cpu))

object A34hChiL3RvvSoc:
  def build(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    ramBytes: BigInt = BigInt("04000000", 16),
    chiTopology: String = "Crossbar",
    chiPipelineStages: Int = 1,
    chiLCreditDepth: Int = 4,
    enableFormalLayers: Boolean = false
  ): SocBuildResult =
    val cfg = AppA3Subsystem.cluster4hChiL3RvvConfig(
      clockHz = clockHz,
      baudRate = baudRate,
      ramBytes = ramBytes,
      chiTopology = chiTopology,
      chiPipelineStages = chiPipelineStages,
      chiLCreditDepth = chiLCreditDepth,
      enableFormalLayers = enableFormalLayers
    )

    val resolved = AppA3Subsystem.buildCluster(cfg).negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"A34hChiL3RvvSoc unresolved connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )

    val a3Regions = cfg.memRegions ++ Vector(cfg.clintRegion) ++ cfg.reriRegion.toVector ++
      Vector(cfg.plicRegion, cfg.uartRegion) ++ cfg.stressRegion.toVector

    val addrMap = ujson.Obj(
      "design" -> ujson.Str("a3_4h_chi_l3_rvv"),
      "top_module" -> ujson.Str(cfg.moduleName),
      "domains" -> ujson.Obj(
        "a3_cluster" -> ujson.Obj(
          "isa" -> ujson.Str("RVA23S64_Sv48_H_V256"),
          "harts" -> ujson.Num(cfg.cpu.hartCount),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str(f"0x${cfg.cpu.resetVector}%x"),
          "l2_cache_bytes" -> ujson.Num(cfg.cpu.l2CacheBytes),
          "l3_cache_bytes" -> ujson.Num(cfg.cpu.l3CacheBytes),
          "chi_interconnect" -> ujson.Bool(cfg.cpu.chiInterconnect),
          "chi_topology" -> ujson.Str(cfg.cpu.chiTopology),
          "external_axi5" -> ujson.Bool(cfg.cpu.externalAxi5),
          "coherent_dma" -> ujson.Bool(cfg.cpu.enableCoherentDma),
          "enable_plic" -> ujson.Bool(cfg.cpu.enablePlic),
          "enable_ecc" -> ujson.Bool(cfg.cpu.enableEcc),
          "jtag_idcode" -> ujson.Str(f"0x${cfg.cpu.jtagIdcode.toLong}%08x"),
          "regions" -> writeJs(a3Regions)
        )
      )
    )
    val spec = ujson.Obj(
      "design" -> ujson.Str("a3_4h_chi_l3_rvv"),
      "topModule" -> ujson.Str(cfg.moduleName),
      "topology" -> writeJs(resolved.spec),
      "domains" -> Export.domains(resolved),
      "edges" -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "generators" -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_))),
      "cpuParameter" -> writeJs(cfg.cpu)
    )
    SocBuildResult("a3_4h_chi_l3_rvv", cfg.moduleName, resolved, addrMap, spec, None, Some(cfg.cpu))

object HeteroA3A1E1E2Soc:
  private val fanClkDef      = zaozi(DitDahFanoutClk)
  private val fanRstDef      = zaozi(DitDahFanoutRst)
  private val timebaseDef    = zaozi(DitDahSocTimebase)
  private val a3CpuDef       = zaozi(DitDahA3SingleCore)
  private val a3RouterDef    = zaozi(DitDahA3SocAxi4Router)
  private val a3MemArbDef    = zaozi(DitDahA3AxiMemArbiter)
  private val a1CpuDef       = zaozi(DitDahA1Module)
  private val a1RouterDef    = zaozi(DitDahA1SocAxiRouter)
  private val a1PlicDef      = zaozi(DitDahA1SynthekePlic)
  private val a1StressDef    = zaozi(DitDahA1StressGen)
  private val uartDef        = zaozi(DitDahA1Uart16550)
  private val ubridgeDef     = zaozi(DitDahUartBridge)
  private val tieOffDef      = zaozi(DitDahUartTapTieOff)
  private val e1CpuDef       = zaozi(DitDahE1Module)
  private val e2CpuDef       = zaozi(DitDahE2AxiLiteCore)
  private val xbar32Def      = zaozi(DitDahAxiLiteXbar32)
  private val sram32Def      = zaozi(DitDahAxiLiteSram32)
  private val clint32Def     = zaozi(DitDahClintTimer32)
  private val timeSinkDef    = zaozi(DitDahTimeValueSink)
  private val rstSinkDef     = zaozi(DitDahResetSink)
  private val l2aBridgeDef   = zaozi(DitDahAxiLiteToAxi4Bridge)
  private val teeDef         = zaozi(DitDahUartTee)
  private val tapDef         = zaozi(DitDahUartRxTap)

  def build(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    ramBytes: BigInt = BigInt("00100000", 16),
    a3RamBytes: BigInt = BigInt("00400000", 16),
    enableFormalLayers: Boolean = false,
    chiInterconnect: Boolean = false,
    chiTopology: String = "Crossbar",
    chiPipelineStages: Int = 1,
    chiLCreditDepth: Int = 4
  ): SocBuildResult =
    val a3Cfg = AppA3Subsystem.sim1hConfig(
      clockHz = clockHz,
      baudRate = baudRate,
      ramBytes = a3RamBytes,
      uartName = "uart3",
      enableStressGen = true,
      enableUartBridge = true,
      enableFormalLayers = enableFormalLayers
    )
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
    val topName = "DitDahSocHeteroA3A1E1E2"

    val design = wrapper(topName) {
      val sysClk = ClockDomain.Properties(frequencyHz = clockHz).declare
      val sysRst = ResetDomain.Properties(activeHigh = true, synchronous = true, clock = sysClk).declare
      val jtagClkOpt = Option.when(e1Cfg.effectiveJtag)(ClockDomain.Properties(frequencyHz = e1Cfg.jtagTckHz).declare)
      val rstShape = ResetProtocol.Shape(activeHigh = true, synchronous = true)
      val a3AxiShape = Axi4Protocol.Shape(
        addressBits = a3Cfg.cpu.physicalAddressBits,
        dataBits = a3Cfg.cpu.axiDataBits,
        idBits = a3Cfg.cpu.axiIdBits
      )
      val a1AxiShape = Axi4Protocol.Shape(
        addressBits = a1Cfg.cpu.physicalAddressBits,
        dataBits = a1Cfg.cpu.axiDataBits,
        idBits = a1Cfg.cpu.axiIdBits
      )
      val liteShape = Axi4LiteProtocol.Shape(addressBits = 32, dataBits = 32)
      val mcuUartAxiShape = a1AxiShape
      val a1BurstLen = math.max(1, 512 / a1Cfg.cpu.axiDataBits)
      val a1Exclusive = a1Cfg.cpu.enableA && !a1Cfg.cpu.clusterInterconnect
      val a1HartCount = a1Cfg.cpu.hartCount
      val a1HasSeip = a1Cfg.cpu.enableSupervisorExternalInterrupt

      // Top-level 6-way SoC clock & reset distributors (o0=A3, o1=A1, o2=E1, o3=E2, o4=e1Tap, o5=e2Tap)
      val socClk = generator(fanClkDef)(using name = "soc_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = outward(ClockProtocol).derive(in)(Right(_))
        val o5 = outward(ClockProtocol).derive(in)(Right(_))
        parameters { edge => edge(in).frequencyHz.toRight("SoC clk").map(DitDahFanoutClkParameter(_, 6)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5)
      }
      val socRst = generator(fanRstDef)(using name = "soc_rst_dist") {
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

      // ================= A3 Out-of-Order Application Domain =================
      val a3Clk = generator(fanClkDef)(using name = "a3_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = outward(ClockProtocol).derive(in)(Right(_))
        val o5 = outward(ClockProtocol).derive(in)(Right(_))
        val o6 = outward(ClockProtocol).derive(in)(Right(_))
        parameters { edge => edge(in).frequencyHz.toRight("A3 clk").map(DitDahFanoutClkParameter(_, 7)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }
      val a3Rst = generator(fanRstDef)(using name = "a3_rst_dist") {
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
      val a3Cpu = generator(a3CpuDef)(using name = "a3_cpu") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val meip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val seip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val axi = outward(Axi4Protocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(a3AxiShape, Axi4Protocol.MasterFacts(cf, rf, maxBurstLen = 4)))
            case _ => Left("A3 CPU AXI")
        }
        val status = outward(SocStatusProtocol).derive(clock)(c => c.facts.toRight("A3 status").map(cf => Endpoint((), SocStatusProtocol.Facts(cf))))
        parameters { _ => Right(DitDahA3SingleCoreParameter(a3Cfg.cpu, a3Cfg.clintRegion.base.toLong, a3Cfg.clintRegion.size.toLong)) }
        (clock = clock, reset = reset, meip = meip, seip = seip, axi = axi, status = status)
      }
      val a3Router = generator(a3RouterDef)(using name = "a3_router") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val cpu = inward(Axi4Protocol)
        val mem = outward(Axi4Protocol)
        val uart = outward(Axi4Protocol)
        val plic = outward(Axi4Protocol)
        val stress = Some(outward(Axi4Protocol))
        val ubridge = Some(outward(Axi4Protocol))

        val memPort = mem.derive(cpu)(Axi4Protocol.forwardMaster)
        def toPeriphMaster(m: Endpoint[Axi4Protocol.Shape, Axi4Protocol.MasterFacts]) =
          m.facts match
            case Some(mf) => Right(Endpoint(a1AxiShape, mf.copy(supportsExclusive = false)))
            case None     => Right(Endpoint.open(a1AxiShape))
        val uartPort = uart.derive(cpu)(toPeriphMaster)
        val plicPort = plic.derive(cpu)(toPeriphMaster)
        val stressPort = stress.map(_.derive(cpu)(toPeriphMaster))
        val ubridgePort = ubridge.map(_.derive(cpu)(toPeriphMaster))
        val cpuPort = cpu.derive((memPort, uartPort, plicPort, stressPort.get, ubridgePort.get)) { case (m, u, p, s, b) =>
          Axi4Protocol.mergeSlaveFacts(a3AxiShape, sysClk, sysRst, Seq(m, u, p, s, b), Vector(a3Cfg.clintRegion))
        }
        parameters { edge =>
          val c = edge(cpuPort)
          Right(DitDahA3SocAxi4RouterParameter(
            addressBits = c.addressBits, dataBits = c.dataBits, idBits = c.idBits,
            periphAddressBits = a1AxiShape.addressBits, periphDataBits = a1AxiShape.dataBits,
            uartRegion = edge(uartPort).regions.head, plicRegion = edge(plicPort).regions.head,
            stressRegion = Some(edge(stressPort.get).regions.head), ubridgeRegion = Some(edge(ubridgePort.get).regions.head),
            memRegions = edge(memPort).regions
          ))
        }
        (clock = clock, reset = reset, cpu = cpuPort, mem = memPort, uart = uartPort, plic = plicPort, stress = stressPort, ubridge = ubridgePort)
      }
      val a3Uart = generator(uartDef)(using name = "a3_uart3") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a3Cfg.uartRegion), maxBurstLen = 256)))
        val serial = outward(UartProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.DeviceFacts(cf, rf, baudRate, 16)))
            case _ => Left("A3 UART")
        }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A3 UART IRQ")
        }
        parameters { edge =>
          val a = edge(axi); val s = edge(serial)
          Right(DitDahA1Uart16550Parameter(a.addressBits, a.dataBits, a.idBits, s.clockHz.getOrElse(clockHz), s.baudRate, 2, enableFormalLayers))
        }
        (clock = clock, reset = reset, axi = axi, serial = serial, irq = irq)
      }
      val a3Plic = generator(a1PlicDef)(using name = "a3_plic") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a3Cfg.plicRegion), maxBurstLen = 256)))
        val uartIrq = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val stressIrq = Some(inward(InterruptProtocol).fixed(Endpoint(a3Cfg.stressIrqCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh)))))
        val meip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A3 PLIC MEIP")
        }
        val seip = Some(outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A3 PLIC SEIP")
        })
        parameters { edge =>
          val a = edge(axi)
          Right(DitDahA1SynthekePlicParameter(a.addressBits, a.dataBits, a.idBits, a1HartCount, a1HasSeip, a.regions.head.base, a1Cfg.cpu.plicSources, a1Cfg.cpu.plicPriorityBits, a3Cfg.stressIrqCount, enableFormalLayers))
        }
        (clock = clock, reset = reset, axi = axi, uartIrq = uartIrq, stressIrq = stressIrq, meip = meip, seip = seip)
      }
      val a3Stress = generator(a1StressDef)(using name = "a3_stress_gen") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val ctrl = inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a3Cfg.stressRegion.get), maxBurstLen = 256)))
        val dma = outward(Axi4Protocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(a1AxiShape, Axi4Protocol.MasterFacts(cf, rf, maxBurstLen = 16)))
            case _ => Left("A3 StressGen DMA")
        }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(a3Cfg.stressIrqCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A3 StressGen IRQ")
        }
        parameters { edge =>
          val c = edge(ctrl); val d = edge(dma)
          Right(DitDahA1StressGenParameter(c.addressBits, c.dataBits, c.idBits, d.dataBits, d.idBits, edge(irq).lines, math.max(1, a1Cfg.cpu.dmaMaxOutstanding), enableFormalLayers = enableFormalLayers))
        }
        (clock = clock, reset = reset, ctrl = ctrl, dma = dma, irq = irq)
      }
      val a3MemArb = generator(a3MemArbDef)(using name = "a3_mem_arbiter") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val m0 = inward(Axi4Protocol)
        val m1 = inward(Axi4Protocol)
        val out = outward(Axi4Protocol)
        val outPort = out.derive((m0, m1)) { case (a, b) =>
          val mb = (a.facts.map(_.maxBurstLen) ++ b.facts.map(_.maxBurstLen)).foldLeft(4)(math.max)
          Right(Endpoint(a3AxiShape, Axi4Protocol.MasterFacts(sysClk, sysRst, maxBurstLen = mb)))
        }
        val m0Port = m0.derive(outPort)(o => Right(o))
        val m1Port = m1.derive(outPort)(o =>
          o.facts match
            case Some(sf) => Right(Endpoint(a1AxiShape, sf))
            case None     => Right(Endpoint.open(a1AxiShape))
        )
        parameters { _ => Right(DitDahA3AxiMemArbiterParameter(a3AxiShape.addressBits, a3AxiShape.dataBits, a3AxiShape.idBits, a1AxiShape.addressBits, a1AxiShape.dataBits)) }
        (clock = clock, reset = reset, m0 = m0Port, m1 = m1Port, out = outPort)
      }
      val a3Ubridge = generator(ubridgeDef)(using name = "a3_uart_bridge") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a3Cfg.ubridgeRegion.get), maxBurstLen = 256)))
        val ch0 = inward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
        val ch1 = inward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
        parameters { edge =>
          val a = edge(axi)
          Right(DitDahUartBridgeParameter(a.addressBits, a.dataBits, a.idBits, a3Cfg.ubridgeRegion.get.base.toLong, enableFormalLayers = enableFormalLayers))
        }
        (clock = clock, reset = reset, axi = axi, ch0 = ch0, ch1 = ch1)
      }
      val a3UbTie = generator(tieOffDef)(using name = "a3_ubridge_tieoff") {
        val ch0 = outward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
        val ch1 = outward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
        parameters { _ => Right(DitDahUartTapTieOffParameter()) }
        (ch0 = ch0, ch1 = ch1)
      }

      a3Clk.in <-- socClk.o0; a3Rst.in <-- socRst.o0
      a3Cpu.clock <-- a3Clk.o0; a3Router.clock <-- a3Clk.o1; a3Uart.clock <-- a3Clk.o2; a3Plic.clock <-- a3Clk.o3
      a3Stress.clock <-- a3Clk.o4; a3MemArb.clock <-- a3Clk.o5; a3Ubridge.clock <-- a3Clk.o6
      a3Cpu.reset <-- a3Rst.o0; a3Router.reset <-- a3Rst.o1; a3Uart.reset <-- a3Rst.o2; a3Plic.reset <-- a3Rst.o3
      a3Stress.reset <-- a3Rst.o4; a3MemArb.reset <-- a3Rst.o5; a3Ubridge.reset <-- a3Rst.o6
      a3Router.cpu <-- a3Cpu.axi
      a3Uart.axi <-- a3Router.uart
      a3Plic.axi <-- a3Router.plic
      a3Stress.ctrl <-- a3Router.stress.get
      a3MemArb.m0 <-- a3Router.mem
      a3MemArb.m1 <-- a3Stress.dma
      a3Ubridge.axi <-- a3Router.ubridge.get
      a3Ubridge.ch0 <-- a3UbTie.ch0; a3Ubridge.ch1 <-- a3UbTie.ch1
      a3Plic.uartIrq <-- a3Uart.irq
      a3Plic.stressIrq.get <-- a3Stress.irq
      a3Cpu.meip <-- a3Plic.meip
      a3Cpu.seip <-- a3Plic.seip.get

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
            case _ => Left("A1 timebase")
        }
        parameters { edge => Right(DitDahSocTimebaseParameter(edge(pulse).clockHz.getOrElse(clockHz), edge(pulse).targetHz, enableFormalLayers)) }
        (clock = clock, reset = reset, pulse = pulse)
      }
      val a1Cpu = generator(a1CpuDef)(using name = "a1_cpu") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val timeTick = inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, a1Cfg.timebaseHz)))
        val meip = inward(InterruptProtocol).fixed(Endpoint(a1HartCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val seip = Option.when(a1HasSeip)(inward(InterruptProtocol).fixed(Endpoint(a1HartCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh)))))
        val axi = outward(Axi4Protocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(a1AxiShape, Axi4Protocol.MasterFacts(cf, rf, maxBurstLen = a1BurstLen, supportsExclusive = a1Exclusive)))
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
            case (Some(cf), Some(rf)) => Right(Endpoint(a1HartCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A1 PLIC MEIP")
        }
        val seip = Option.when(a1HasSeip)(outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(a1HartCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A1 PLIC SEIP")
        })
        parameters { edge =>
          val a = edge(axi)
          Right(DitDahA1SynthekePlicParameter(a.addressBits, a.dataBits, a.idBits, a1HartCount, a1HasSeip, a.regions.head.base, a1Cfg.cpu.plicSources, a1Cfg.cpu.plicPriorityBits, a1Cfg.stressIrqCount, enableFormalLayers))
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
            case _ => Left("A1 StressGen DMA")
        }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(a1Cfg.stressIrqCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A1 StressGen IRQ")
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

      a1Clk.in <-- socClk.o1; a1Rst.in <-- socRst.o1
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

      e1Clk.in <-- socClk.o2; e1Rst.in <-- socRst.o2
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

      e2Clk.in <-- socClk.o3; e2Rst.in <-- socRst.o3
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

      e1Tap.clock <-- socClk.o4; e2Tap.clock <-- socClk.o5
      e1Tap.reset <-- socRst.o4; e2Tap.reset <-- socRst.o5
      e1Tee.in <-- e1Uart.serial; e2Tee.in <-- e2Uart.serial
      e1Tap.serial <-- e1Tee.tap; e2Tap.serial <-- e2Tee.tap
      a1Ubridge.ch0 <-- e1Tap.out; a1Ubridge.ch1 <-- e2Tap.out

      // ================= Top-Level Boundaries =================
      val clockB = socClk.in.boundary(Endpoint((), sysClk))(using name = "clock")
      val resetB = socRst.in.boundary(Endpoint(rstShape, sysRst))(using name = "reset")
      val memB = a1Router.mem.boundary(
        Endpoint(a1AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, a1Cfg.memRegions, maxBurstLen = 256, supportsExclusive = a1Exclusive))
      )(using name = "mem")
      val a3MemB = a3MemArb.out.boundary(
        Endpoint(a3AxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, a3Cfg.memRegions, maxBurstLen = 256))
      )(using name = "a3Mem")
      val uart0B = a1Uart.serial.boundary(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.PeerFacts(baudRate)))(using name = "uart0")
      val uart1B = e1Tee.out.boundary(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.PeerFacts(baudRate)))(using name = "uart1")
      val uart2B = e2Tee.out.boundary(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.PeerFacts(baudRate)))(using name = "uart2")
      val uart3B = a3Uart.serial.boundary(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, false), UartProtocol.PeerFacts(baudRate)))(using name = "uart3")
      val e1JtagB = (e1Cpu.jtag, jtagClkOpt) match
        case (Some(j), Some(jClk)) => Vector(j.boundary(Endpoint(JtagProtocol.Shape(5), JtagProtocol.ControllerFacts(jClk)))(using name = "e1Jtag"))
        case _ => Vector.empty
      val a3StatusB = a3Cpu.status.boundary(Endpoint((), SocStatusProtocol.Facts(sysClk)))(using name = "a3Status")
      val a1StatusB = a1Cpu.status.boundary(Endpoint((), SocStatusProtocol.Facts(sysClk)))(using name = "a1Status")
      val e1StatusB = e1Cpu.status.boundary(Endpoint(E1StatusProtocol.Shape(e1CpuParam.hasExtendedStatus), E1StatusProtocol.Facts(sysClk)))(using name = "e1Status")
      val e2StatusB = e2Cpu.status.boundary(Endpoint((), SocStatusProtocol.Facts(sysClk)))(using name = "e2Status")

      HeteroQuadSocPorts(
        clockB, resetB, memB, a3MemB,
        uart0B, uart1B, uart2B, uart3B,
        e1JtagB, a3StatusB, a1StatusB, e1StatusB, e2StatusB
      )
    }

    val resolved = design.negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"HeteroA3A1E1E2Soc unresolved connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )

    val a3Regions = a3Cfg.memRegions ++ Vector(a3Cfg.clintRegion, a3Cfg.plicRegion, a3Cfg.uartRegion) ++
      a3Cfg.stressRegion.toVector ++ a3Cfg.ubridgeRegion.toVector
    val a1Regions = a1Cfg.memRegions ++ Vector(
      AddressRange("aclint", BigInt("02000000", 16), BigInt("00010000", 16)),
      a1Cfg.plicRegion,
      a1Cfg.uartRegion
    ) ++ a1Cfg.stressRegion.toVector ++ a1Cfg.ubridgeRegion.toVector

    val addrMap = ujson.Obj(
      "design" -> ujson.Str("hetero_a3_a1_e1_e2"),
      "top_module" -> ujson.Str(topName),
      "isolation" -> ujson.Str("strict_per_domain_address_space"),
      "domains" -> ujson.Obj(
        "a3" -> ujson.Obj(
          "isa" -> ujson.Str("RVA23S64_Sv48_H_V128"),
          "clock_hz" -> ujson.Num(clockHz.toDouble),
          "uart_baud" -> ujson.Num(baudRate),
          "reset_vector" -> ujson.Str(f"0x${a3Cfg.cpu.resetVector}%x"),
          "axi_data_bits" -> ujson.Num(a3Cfg.cpu.axiDataBits),
          "vector_vlen" -> ujson.Num(a3Cfg.cpu.vectorVlen),
          "regions" -> writeJs(a3Regions)
        ),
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
      "design" -> ujson.Str("hetero_a3_a1_e1_e2"),
      "topModule" -> ujson.Str(topName),
      "topology" -> writeJs(resolved.spec),
      "domains" -> Export.domains(resolved),
      "edges" -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "generators" -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_))),
      "a1CpuParameter" -> writeJs(a1Cfg.cpu),
      "a3CpuParameter" -> writeJs(a3Cfg.cpu)
    )
    SocBuildResult("hetero_a3_a1_e1_e2", topName, resolved, addrMap, spec, Some(a1Cfg.cpu), Some(a3Cfg.cpu))
