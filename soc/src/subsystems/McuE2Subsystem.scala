// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc.subsystems

import com.vowstar.ditdah.a1.{DitDahA1Uart16550, DitDahA1Uart16550Parameter}
import com.vowstar.ditdah.protocol.*
import com.vowstar.ditdah.soc.ip.*
import ditdah_e2.{AxiLite as DitDahE2AxiLite, DitDahE2, Parameters as DitDahE2Parameters}
import me.jiuyang.syntheke.*
import me.jiuyang.syntheke.zaozi.zaozi
import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{generator as hwGenerator, *, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*
import upickle.default.ReadWriter

class McuE2StatusBundle(extended: Boolean = false) extends Bundle:
  val trap:      BundleField[Bool]         = Aligned(Bool())
  val busy:      BundleField[Bool]         = Aligned(Bool())
  val sleep:     BundleField[Bool]         = Aligned(Bool())
  val halted:    Option[BundleField[Bool]] = Option.when(extended)(Aligned(Bool()))
  val err:       Option[BundleField[Bool]] = Option.when(extended)(Aligned(Bool()))
  val debugWake: Option[BundleField[Bool]] = Option.when(extended)(Aligned(Bool()))

case class DitDahE2AxiLiteCoreParameter(
  resetVector: Long = 0L,
  nmiVector: Long = 0x40L,
  hartId: Long = 0L,
  mimpid: Long = 0x00010000L,
  enableM: Boolean = true,
  enableC: Boolean = true,
  enableZba: Boolean = true,
  enableZbb: Boolean = true,
  enableZbs: Boolean = true,
  axiConcurrent: Boolean = true,
  branchPrediction: Boolean = true,
  enableTrace: Boolean = false,
  enableDebug: Boolean = false,
  enableJtag: Boolean = false,
  jtagIdcode: Option[Long] = None,
  enableDft: Boolean = false,
  enableWarmReset: Boolean = false,
  enableBootStraps: Boolean = false,
  enableNmi: Boolean = false,
  enableAlwaysOnClock: Boolean = false,
  enableCoreStatus: Boolean = false,
  enableFormalLayers: Boolean = false
) extends Parameter derives ReadWriter:
  def core: DitDahE2Parameters = DitDahE2Parameters(
    resetVector = resetVector,
    enableM = enableM,
    enableC = enableC,
    enableDebug = enableDebug,
    enableZba = enableZba,
    enableZbb = enableZbb,
    enableZbs = enableZbs,
    enableJtag = enableJtag,
    jtagIdcode = jtagIdcode,
    axiConcurrent = axiConcurrent,
    branchPrediction = branchPrediction,
    enableTrace = enableTrace,
    enableDft = enableDft,
    enableWarmReset = enableWarmReset,
    enableBootStraps = enableBootStraps,
    enableNmi = enableNmi,
    enableAlwaysOnClock = enableAlwaysOnClock,
    enableCoreStatus = enableCoreStatus,
    enableFormalLayers = enableFormalLayers
  )

class DitDahE2AxiLiteCoreLayers(p: DitDahE2AxiLiteCoreParameter) extends LayerInterface(p):
  def layers = if p.core.enableFormalLayers then Seq(DitDahSocLayerSchema.formalLayer) else Seq.empty

class DitDahE2AxiLiteCoreProbe(p: DitDahE2AxiLiteCoreParameter)
    extends DVBundle[DitDahE2AxiLiteCoreParameter, DitDahE2AxiLiteCoreLayers](p)

class DitDahE2AxiLiteCoreIO(p: DitDahE2AxiLiteCoreParameter) extends HWBundle(p):
  val clock     = Flipped(new ClockBundle)
  val aonClock  = Option.when(p.enableAlwaysOnClock)(Flipped(new ClockBundle))
  val reset     = Flipped(new ResetBundle)
  val warmReset = Option.when(p.enableWarmReset)(Flipped(new ResetBundle))
  val axi       = Aligned(new Axi4LiteBundle(32, 32))
  val msip      = Flipped(new IrqLinesBundle(1))
  val mtip      = Flipped(new IrqLinesBundle(1))
  val meip      = Flipped(new IrqLinesBundle(1))
  val timeValue = Flipped(new TimeValueBundle)
  val jtag      = Option.when(p.enableJtag)(Flipped(new JtagBundle))
  val dft       = Option.when(p.enableDft)(Flipped(new SocDftBundle))
  val bringup   = Option.when(p.enableBootStraps || p.enableNmi)(Flipped(new SocBringupBundle))
  val status    = Aligned(new McuE2StatusBundle(p.enableCoreStatus))

@hwGenerator
object DitDahE2AxiLiteCore
    extends Generator[
      DitDahE2AxiLiteCoreParameter,
      DitDahE2AxiLiteCoreLayers,
      DitDahE2AxiLiteCoreIO,
      DitDahE2AxiLiteCoreProbe
    ]:
  override def moduleName(p: DitDahE2AxiLiteCoreParameter): String =
    if p.enableCoreStatus || p.enableJtag || p.enableDft then "DitDahE2AxiLiteMpwCore"
    else "DitDahE2AxiLiteCore"

  def architecture(p: DitDahE2AxiLiteCoreParameter) =
    val io = summon[Interface[DitDahE2AxiLiteCoreIO]]
    val cpu = DitDahE2.instantiate(p.core)
    val adapter = DitDahE2AxiLite.instantiate(p.core)

    cpu.io.clock :<= io.clock
    for aonIn <- io.aonClock; aonDst <- cpu.io.aonClock do aonDst :<= aonIn
    cpu.io.reset :<= io.reset
    for wrIn <- io.warmReset; wrDst <- cpu.io.warmReset do wrDst :<= wrIn
    for dftIn <- io.dft; dftDst <- cpu.io.dft do
      dftDst.testMode := dftIn.testMode
      dftDst.scanEnable := dftIn.scanEnable
    for jIn <- io.jtag; jDst <- cpu.io.jtag do
      jDst.tck := jIn.tck
      jDst.trstN := jIn.trstN
      jDst.tms := jIn.tms
      jDst.tdi := jIn.tdi
      jIn.tdo := jDst.tdo
      jIn.tdoEnable := jDst.tdoEnable
    io.bringup.foreach { b =>
      cpu.io.resetVector.foreach(_ := BigInt(p.resetVector).U(32))
      cpu.io.resethaltreq.foreach(_ := b.resethaltreq)
      cpu.io.hartId.foreach(_ := BigInt(p.hartId).U(32))
      cpu.io.mimpid.foreach(_ := BigInt(p.mimpid).U(32))
      cpu.io.jtagIdcode.foreach(_ := BigInt(p.jtagIdcode.getOrElse(0xe2000001L)).U(32))
      cpu.io.nmi.foreach(_ := b.nmi)
      cpu.io.nmiVector.foreach(_ := BigInt(p.nmiVector).U(32))
    }
    cpu.io.msip  :<= io.msip
    cpu.io.mtip  :<= io.mtip
    cpu.io.meip  :<= io.meip
    cpu.io.timeValue := io.timeValue.value

    adapter.io.clock :<= io.clock
    val warmRstBool: Referable[Bool] = io.warmReset.map(_.reset.asBool).getOrElse(false.B)
    val sysRstBool: Referable[Bool] = cpu.io.systemReset.map(_.reset.asBool).getOrElse(false.B)
    adapter.io.reset.reset := (io.reset.reset.asBool | warmRstBool | sysRstBool).asReset
    adapter.io.instruction :<>= cpu.io.instruction
    adapter.io.data :<>= cpu.io.data
    io.axi :<>= adapter.io.axi

    val axiBusy = adapter.io.axi.ar.valid | adapter.io.axi.aw.valid | adapter.io.axi.w.valid |
      adapter.io.axi.r.ready | adapter.io.axi.b.ready |
      cpu.io.instruction.request.valid | cpu.io.data.request.valid

    io.status.trap  := cpu.io.retire.map(_.trap).getOrElse(cpu.io.status.lockup.getOrElse(false.B))
    io.status.busy  := !cpu.io.status.sleeping
    io.status.sleep := cpu.io.status.sleeping & !axiBusy
    io.status.halted.foreach(_ := cpu.io.status.halted.get)
    io.status.err.foreach(_ := cpu.io.status.lockup.get)
    io.status.debugWake.foreach(_ := cpu.io.status.debugWake.get | axiBusy)

final case class McuE2Config(
  moduleName: String = "DitDahMcuE2",
  clockHz: Long = 40000000L,
  timebaseHz: Long = 1000000L,
  baudRate: Int = 115200,
  sramBytes: Int = 131072,
  enableDebug: Boolean = false,
  enableJtag: Boolean = false,
  jtagIdcode: Option[Long] = None,
  jtagTckHz: Long = 5000000L,
  enableDft: Boolean = false,
  enableWarmReset: Boolean = false,
  enableBootStraps: Boolean = false,
  enableNmi: Boolean = false,
  enableAlwaysOnClock: Boolean = false,
  enableCoreStatus: Boolean = false,
  useVerilogMem: Boolean = false,
  enableFormalLayers: Boolean = false
):
  val sramRegion: AddressRange = AddressRange("sram", BigInt("00000000", 16), BigInt(sramBytes))
  val clintRegion: AddressRange = AddressRange("clint", BigInt("02000000", 16), BigInt("00010000", 16))
  val uartRegion: AddressRange = AddressRange("uart2", BigInt("10000000", 16), BigInt("00001000", 16))
  def effectiveJtag: Boolean = enableJtag && !enableFormalLayers
  def coreParameter: DitDahE2AxiLiteCoreParameter = DitDahE2AxiLiteCoreParameter(
    resetVector = 0L,
    enableM = true,
    enableC = true,
    enableZba = true,
    enableZbb = true,
    enableZbs = true,
    axiConcurrent = true,
    branchPrediction = true,
    enableTrace = false,
    enableDebug = enableDebug && !enableFormalLayers,
    enableJtag = effectiveJtag,
    jtagIdcode = if effectiveJtag then jtagIdcode else None,
    enableDft = enableDft,
    enableWarmReset = enableWarmReset,
    enableBootStraps = enableBootStraps,
    enableNmi = enableNmi,
    enableAlwaysOnClock = enableAlwaysOnClock,
    enableCoreStatus = enableCoreStatus,
    enableFormalLayers = enableFormalLayers
  )

final case class McuE2Ports(
  clock: InwardBoundary[ClockProtocol.type],
  reset: InwardBoundary[ResetProtocol.type],
  uart: OutwardBoundary[UartProtocol.type],
  status: OutwardBoundary[SocStatusProtocol.type]
)

final case class McuE2Hierarchical(
  resolved: ResolvedDesign[McuE2Ports],
  clkInput: DomainInput[ClockDomain.type],
  rstInput: DomainInput[ResetDomain.type]
)

object McuE2Subsystem:
  private val clkDef      = zaozi(DitDahFanoutClk)
  private val rstDef      = zaozi(DitDahFanoutRst)
  private val timebaseDef = zaozi(DitDahSocTimebase)
  private val cpuDef      = zaozi(DitDahE2AxiLiteCore)
  private val xbarDef     = zaozi(DitDahAxiLiteXbar32)
  private val sramDef     = zaozi(DitDahAxiLiteSram32)
  private val clintDef    = zaozi(DitDahClintTimer32)
  private val bridgeDef   = zaozi(DitDahAxiLiteToAxi4Bridge)
  private val uartDef     = zaozi(DitDahA1Uart16550)

  private def buildCore(cfg: McuE2Config, standalone: Boolean): (Wrapper[McuE2Ports], () => Option[DomainInput[ClockDomain.type]], () => Option[DomainInput[ResetDomain.type]]) =
    var clkInOpt = Option.empty[DomainInput[ClockDomain.type]]
    var rstInOpt = Option.empty[DomainInput[ResetDomain.type]]

    val w = wrapper(cfg.moduleName) {
      val sysClk: DomainRef[ClockDomain.type] =
        if standalone then ClockDomain.Properties(frequencyHz = cfg.clockHz).declare
        else
          val c = ClockDomain.input(using name = "sysClk")
          clkInOpt = Some(c)
          c
      val sysRst: DomainRef[ResetDomain.type] =
        if standalone then ResetDomain.Properties(activeHigh = true, synchronous = true, clock = sysClk).declare
        else
          val r = ResetDomain.input(using name = "sysRst")
          rstInOpt = Some(r)
          r

      val rstShape = ResetProtocol.Shape(activeHigh = true, synchronous = true)
      val liteShape = Axi4LiteProtocol.Shape(addressBits = 32, dataBits = 32)
      val uartAxiShape = Axi4Protocol.Shape(addressBits = 32, dataBits = 64, idBits = 1)

      val clkDist = generator(clkDef)(using name = "e2_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = outward(ClockProtocol).derive(in)(Right(_))
        val o5 = outward(ClockProtocol).derive(in)(Right(_))
        val o6 = outward(ClockProtocol).derive(in)(Right(_))
        parameters { edge =>
          Right(DitDahFanoutClkParameter(edge(in).frequencyHz.getOrElse(cfg.clockHz), outputs = 7))
        }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }

      val rstDist = generator(rstDef)(using name = "e2_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        val o4 = outward(ResetProtocol).derive(in)(Right(_))
        val o5 = outward(ResetProtocol).derive(in)(Right(_))
        val o6 = outward(ResetProtocol).derive(in)(Right(_))
        parameters { edge =>
          val r = edge(in)
          Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, outputs = 7))
        }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }

      val timebase = generator(timebaseDef)(using name = "e2_timebase") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val pulse = outward(PulseProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), PulseProtocol.Facts(cf, rf, cfg.timebaseHz)))
            case _ => Left("E2 timebase requires bound clock and reset")
        }
        parameters { edge =>
          val p = edge(pulse)
          Right(DitDahSocTimebaseParameter(p.clockHz.getOrElse(cfg.clockHz), p.targetHz, cfg.enableFormalLayers))
        }
        (clock = clock, reset = reset, pulse = pulse)
      }

      val cpu = generator(cpuDef)(using name = "e2_cpu") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = outward(Axi4LiteProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(liteShape, Axi4LiteProtocol.MasterFacts(cf, rf)))
            case _ => Left("DitDahE2 AXI4-Lite requires bound clock and reset")
        }
        val msip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val mtip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val meip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val timeValue = inward(TimeValueProtocol).fixed(Endpoint((), TimeValueProtocol.Facts(sysClk, sysRst)))
        val status = outward(SocStatusProtocol).derive(clock) { c =>
          c.facts.toRight("DitDahE2 status requires clock").map(cf => Endpoint((), SocStatusProtocol.Facts(cf)))
        }
        parameters { _ => Right(cfg.coreParameter) }
        (clock = clock, reset = reset, axi = axi, msip = msip, mtip = mtip, meip = meip, timeValue = timeValue, status = status)
      }

      val xbar = generator(xbarDef)(using name = "e2_xbar") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val cpu = inward(Axi4LiteProtocol)
        val sram = outward(Axi4LiteProtocol)
        val clint = outward(Axi4LiteProtocol)
        val uart = outward(Axi4LiteProtocol)

        val sramPort = sram.derive(cpu)(Axi4LiteProtocol.forwardMaster)
        val clintPort = clint.derive(cpu)(Axi4LiteProtocol.forwardMaster)
        val uartPort = uart.derive(cpu)(Axi4LiteProtocol.forwardMaster)
        val cpuPort = cpu.derive((sramPort, clintPort, uartPort)) { case (s, c, u) =>
          Axi4LiteProtocol.mergeSlaveFacts(liteShape, sysClk, sysRst, Seq(s, c, u))
        }
        parameters { edge =>
          Right(
            DitDahAxiLiteXbar32Parameter(
              addressBits = 32,
              dataBits = 32,
              sramRegion = edge(sramPort).regions.head,
              clintRegion = edge(clintPort).regions.head,
              uartRegion = edge(uartPort).regions.head,
              enableFormalLayers = cfg.enableFormalLayers
            )
          )
        }
        (clock = clock, reset = reset, cpu = cpuPort, sram = sramPort, clint = clintPort, uart = uartPort)
      }

      val sram = generator(sramDef)(using name = "e2_sram") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4LiteProtocol).fixed(
          Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(cfg.sramRegion)))
        )
        parameters { _ =>
          Right(
            DitDahAxiLiteSram32Parameter(
              memBytes = cfg.sramBytes,
              useVerilogMem = cfg.useVerilogMem,
              enableFormalLayers = cfg.enableFormalLayers
            )
          )
        }
        (clock = clock, reset = reset, axi = axi)
      }

      val clint = generator(clintDef)(using name = "e2_clint") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val timeTick = inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, cfg.timebaseHz)))
        val axi = inward(Axi4LiteProtocol).fixed(
          Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(cfg.clintRegion)))
        )
        val msip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("E2 CLINT msip requires bound clock and reset")
        }
        val mtip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("E2 CLINT mtip requires bound clock and reset")
        }
        val timeValue = outward(TimeValueProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), TimeValueProtocol.Facts(cf, rf)))
            case _ => Left("E2 CLINT timeValue requires bound clock and reset")
        }
        parameters { _ =>
          Right(DitDahClintTimer32Parameter(baseAddress = cfg.clintRegion.base.toLong, enableFormalLayers = cfg.enableFormalLayers))
        }
        (clock = clock, reset = reset, timeTick = timeTick, axi = axi, msip = msip, mtip = mtip, timeValue = timeValue)
      }

      val bridge = generator(bridgeDef)(using name = "e2_uart_bridge") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val lite = inward(Axi4LiteProtocol)
        val axi = outward(Axi4Protocol)

        val axiPort = axi.derive(lite) { l =>
          l.facts match
            case Some(mf) => Right(Endpoint(uartAxiShape, Axi4Protocol.MasterFacts(mf.clock, mf.reset, maxBurstLen = 1)))
            case None     => Right(Endpoint.open(uartAxiShape))
        }
        val litePort = lite.derive(axiPort) { a =>
          a.facts match
            case Some(sf) => Right(Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sf.clock, sf.reset, sf.regions)))
            case None     => Right(Endpoint.open(liteShape))
        }
        parameters { _ =>
          Right(
            DitDahAxiLiteToAxi4BridgeParameter(
              liteAddressBits = 32,
              liteDataBits = 32,
              axiAddressBits = 32,
              axiDataBits = 64,
              axiIdBits = 1,
              enableFormalLayers = cfg.enableFormalLayers
            )
          )
        }
        (clock = clock, reset = reset, lite = litePort, axi = axiPort)
      }

      val uart = generator(uartDef)(using name = "e2_uart") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(
          Endpoint(uartAxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(cfg.uartRegion), maxBurstLen = 256))
        )
        val serial = outward(UartProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) =>
              Right(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, flowControl = false), UartProtocol.DeviceFacts(cf, rf, cfg.baudRate, oversample = 16)))
            case _ => Left("E2 UART requires bound clock and reset")
        }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("E2 UART IRQ requires bound clock and reset")
        }
        parameters { edge =>
          val s = edge(serial)
          Right(
            DitDahA1Uart16550Parameter(
              addressBits = 32,
              dataBits = 64,
              idBits = 1,
              clockHz = s.clockHz.getOrElse(cfg.clockHz),
              defaultBaud = s.baudRate,
              regShift = 2,
              enableFormalLayers = cfg.enableFormalLayers
            )
          )
        }
        (clock = clock, reset = reset, axi = axi, serial = serial, irq = irq)
      }

      cpu.clock      <-- clkDist.o0
      xbar.clock     <-- clkDist.o1
      sram.clock     <-- clkDist.o2
      clint.clock    <-- clkDist.o3
      bridge.clock   <-- clkDist.o4
      uart.clock     <-- clkDist.o5
      timebase.clock <-- clkDist.o6

      cpu.reset      <-- rstDist.o0
      xbar.reset     <-- rstDist.o1
      sram.reset     <-- rstDist.o2
      clint.reset    <-- rstDist.o3
      bridge.reset   <-- rstDist.o4
      uart.reset     <-- rstDist.o5
      timebase.reset <-- rstDist.o6

      clint.timeTick <-- timebase.pulse
      xbar.cpu       <-- cpu.axi
      sram.axi       <-- xbar.sram
      clint.axi      <-- xbar.clint
      bridge.lite    <-- xbar.uart
      uart.axi       <-- bridge.axi
      cpu.msip       <-- clint.msip
      cpu.mtip       <-- clint.mtip
      cpu.meip       <-- uart.irq
      cpu.timeValue  <-- clint.timeValue

      val clockB = clkDist.in.boundary(Endpoint((), sysClk))(using name = "clock")
      val resetB = rstDist.in.boundary(Endpoint(rstShape, sysRst))(using name = "reset")
      val uartB = uart.serial.boundary(
        Endpoint(UartProtocol.Shape(8, UartParity.None, 1, flowControl = false), UartProtocol.PeerFacts(cfg.baudRate))
      )(using name = "uart2")
      val statusB = cpu.status.boundary(Endpoint((), SocStatusProtocol.Facts(sysClk)))(using name = "status")

      McuE2Ports(clockB, resetB, uartB, statusB)
    }
    (w, () => clkInOpt, () => rstInOpt)

  def build(cfg: McuE2Config): Wrapper[McuE2Ports] =
    buildCore(cfg, standalone = true)._1
