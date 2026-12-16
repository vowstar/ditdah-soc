// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc.subsystems

import com.vowstar.ditdah.a1.{DitDahA1Uart16550, DitDahA1Uart16550Parameter}
import com.vowstar.ditdah.e1.{DitDahE1Module, DitDahE1Parameter}
import com.vowstar.ditdah.protocol.*
import com.vowstar.ditdah.soc.ip.*
import me.jiuyang.syntheke.*
import me.jiuyang.syntheke.zaozi.zaozi
import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{generator as hwGenerator, *, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*
import upickle.default.ReadWriter

case class DitDahE1MpwCoreParameter(
  resetVector: Long = 0L,
  nmiVector: Long = 0x40L,
  mimpid: Long = 0x00010000L,
  jtagIdcode: Long = 0xe1000001L,
  enableC: Boolean = true,
  enableZifencei: Boolean = true,
  enableZmmul: Boolean = true,
  enableZba: Boolean = true,
  enableFormalLayers: Boolean = false
) extends Parameter derives ReadWriter:
  lazy val cpu: DitDahE1Parameter = DitDahE1Parameter(
    resetVector = resetVector.toInt,
    enableTrace = false,
    enableFormalLayers = enableFormalLayers,
    enableJtag = !enableFormalLayers,
    jtagIdcode = jtagIdcode,
    enableC = enableC,
    enableZifencei = enableZifencei,
    enableZmmul = enableZmmul,
    multiplyBitsPerCycle = 1,
    prefetchWindowBits = 0,
    enableZba = enableZba,
    enableDft = true,
    enableWarmReset = true,
    enableBootStraps = true,
    enableNmi = true,
    enableAonClock = true
  )

class DitDahE1MpwCoreLayers(p: DitDahE1MpwCoreParameter) extends LayerInterface(p):
  def layers = Seq(Layer("DV")) ++ (if p.cpu.enableFormalLayers then Seq(DitDahSocLayerSchema.formalLayer) else Seq.empty)

class DitDahE1MpwCoreProbe(p: DitDahE1MpwCoreParameter)
    extends DVBundle[DitDahE1MpwCoreParameter, DitDahE1MpwCoreLayers](p)

class DitDahE1MpwCoreIO(p: DitDahE1MpwCoreParameter) extends HWBundle(p):
  val clock     = Flipped(new ClockBundle)
  val aonClock  = Flipped(new ClockBundle)
  val reset     = Flipped(new ResetBundle)
  val warmReset = Flipped(new ResetBundle)
  val axi       = Aligned(new Axi4LiteBundle(32, 32))
  val msip      = Flipped(new IrqLinesBundle(1))
  val mtip      = Flipped(new IrqLinesBundle(1))
  val meip      = Flipped(new IrqLinesBundle(1))
  val jtag      = Flipped(new JtagBundle)
  val dft       = Flipped(new SocDftBundle)
  val bringup   = Flipped(new SocBringupBundle)
  val status    = Aligned(new SocE1MpwStatusBundle)

@hwGenerator
object DitDahE1MpwCore
    extends Generator[
      DitDahE1MpwCoreParameter,
      DitDahE1MpwCoreLayers,
      DitDahE1MpwCoreIO,
      DitDahE1MpwCoreProbe
    ]:
  override def moduleName(p: DitDahE1MpwCoreParameter): String = "DitDahE1MpwCore"

  def architecture(p: DitDahE1MpwCoreParameter) =
    val io = summon[Interface[DitDahE1MpwCoreIO]]
    val cpu = DitDahE1Module.instantiate(p.cpu)

    cpu.io.clock :<= io.clock
    cpu.io.aonClock.get :<= io.aonClock
    cpu.io.reset :<= io.reset
    cpu.io.warmReset.get :<= io.warmReset
    io.axi :<>= cpu.io.axi
    cpu.io.msip :<= io.msip
    cpu.io.mtip :<= io.mtip
    cpu.io.meip :<= io.meip

    val jDst = cpu.io.jtag.get
    jDst.tck := io.jtag.tck
    jDst.trstN := io.jtag.trstN
    jDst.tms := io.jtag.tms
    jDst.tdi := io.jtag.tdi
    io.jtag.tdo := jDst.tdo
    io.jtag.tdoEnable := jDst.tdoEnable

    val dDst = cpu.io.dft.get
    dDst.testMode := io.dft.testMode
    dDst.scanEnable := io.dft.scanEnable

    val bDst = cpu.io.boot.get
    bDst.resetVector := BigInt(p.resetVector).U(32)
    bDst.resethaltreq := io.bringup.resethaltreq
    bDst.mimpid := BigInt(p.mimpid).U(32)
    bDst.jtagIdcode.foreach(_ := BigInt(p.jtagIdcode).U(32))

    val nDst = cpu.io.nmi.get
    nDst.nmi := io.bringup.nmi
    nDst.nmiVector := BigInt(p.nmiVector).U(32)

    io.status.trap := cpu.io.status.trap
    io.status.busy := cpu.io.status.busy
    io.status.sleep := cpu.io.status.sleep
    io.status.irqPending := cpu.io.status.irqPending
    io.status.halted := cpu.io.status.halted.get
    io.status.err := cpu.io.status.lockup.get
    io.status.debugWake := cpu.io.status.debugWake.get

final case class McuE1Config(
  moduleName: String = "DitDahMcuE1",
  clockHz: Long = 40000000L,
  timebaseHz: Long = 1000000L,
  baudRate: Int = 115200,
  sramBytes: Int = 131072,
  enableC: Boolean = true,
  enableZifencei: Boolean = true,
  enableZmmul: Boolean = true,
  enableZba: Boolean = true,
  enableJtag: Boolean = true,
  jtagIdcode: Long = 0x10e10001L,
  jtagTckHz: Long = 5000000L,
  enableDft: Boolean = false,
  enableWarmReset: Boolean = false,
  enableBootStraps: Boolean = false,
  enableNmi: Boolean = false,
  enableAonClock: Boolean = false,
  useVerilogMem: Boolean = false,
  enableFormalLayers: Boolean = false
):
  val sramRegion: AddressRange = AddressRange("sram", BigInt("00000000", 16), BigInt(sramBytes))
  val clintRegion: AddressRange = AddressRange("clint", BigInt("02000000", 16), BigInt("00010000", 16))
  val uartRegion: AddressRange = AddressRange("uart1", BigInt("10000000", 16), BigInt("00001000", 16))
  def effectiveJtag: Boolean = enableJtag && !enableFormalLayers
  def cpuParameter: DitDahE1Parameter = DitDahE1Parameter(
    resetVector = 0,
    enableTrace = false,
    enableFormalLayers = enableFormalLayers,
    enableJtag = effectiveJtag,
    jtagIdcode = jtagIdcode,
    enableC = enableC,
    enableZifencei = enableZifencei,
    enableZmmul = enableZmmul,
    multiplyBitsPerCycle = 1,
    prefetchWindowBits = 0,
    enableZba = enableZba,
    enableDft = enableDft,
    enableWarmReset = enableWarmReset,
    enableBootStraps = enableBootStraps,
    enableNmi = enableNmi,
    enableAonClock = enableAonClock
  )

final case class McuE1Ports(
  clock: InwardBoundary[ClockProtocol.type],
  reset: InwardBoundary[ResetProtocol.type],
  uart: OutwardBoundary[UartProtocol.type],
  status: OutwardBoundary[E1StatusProtocol.type],
  jtag: Vector[InwardBoundary[JtagProtocol.type]]
)

final case class McuE1Hierarchical(
  resolved: ResolvedDesign[McuE1Ports],
  clkInput: DomainInput[ClockDomain.type],
  rstInput: DomainInput[ResetDomain.type],
  jtagClkInput: Option[DomainInput[ClockDomain.type]]
)

object McuE1Subsystem:
  private val clkDef      = zaozi(DitDahFanoutClk)
  private val rstDef      = zaozi(DitDahFanoutRst)
  private val timebaseDef = zaozi(DitDahSocTimebase)
  private val cpuDef      = zaozi(DitDahE1Module)
  private val xbarDef     = zaozi(DitDahAxiLiteXbar32)
  private val sramDef     = zaozi(DitDahAxiLiteSram32)
  private val clintDef    = zaozi(DitDahClintTimer32)
  private val timeSinkDef  = zaozi(DitDahTimeValueSink)
  private val rstSinkDef   = zaozi(DitDahResetSink)
  private val bridgeDef    = zaozi(DitDahAxiLiteToAxi4Bridge)
  private val uartDef     = zaozi(DitDahA1Uart16550)

  private def buildCore(cfg: McuE1Config, standalone: Boolean): (Wrapper[McuE1Ports], () => Option[DomainInput[ClockDomain.type]], () => Option[DomainInput[ResetDomain.type]], () => Option[DomainInput[ClockDomain.type]]) =
    var clkInOpt = Option.empty[DomainInput[ClockDomain.type]]
    var rstInOpt = Option.empty[DomainInput[ResetDomain.type]]
    var jtagInOpt = Option.empty[DomainInput[ClockDomain.type]]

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
      val jtagClkOpt: Option[DomainRef[ClockDomain.type]] =
        Option.when(cfg.effectiveJtag) {
          if standalone then ClockDomain.Properties(frequencyHz = cfg.jtagTckHz).declare
          else
            val j = ClockDomain.input(using name = "jtagClk")
            jtagInOpt = Some(j)
            j
        }

      val rstShape = ResetProtocol.Shape(activeHigh = true, synchronous = true)
      val liteShape = Axi4LiteProtocol.Shape(addressBits = 32, dataBits = 32)
      val uartAxiShape = Axi4Protocol.Shape(addressBits = 32, dataBits = 64, idBits = 1)
      val cpuParam = cfg.cpuParameter

      val clkDist = generator(clkDef)(using name = "e1_clk_dist") {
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

      val rstDist = generator(rstDef)(using name = "e1_rst_dist") {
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

      val timebase = generator(timebaseDef)(using name = "e1_timebase") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val pulse = outward(PulseProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), PulseProtocol.Facts(cf, rf, cfg.timebaseHz)))
            case _ => Left("E1 timebase requires bound clock and reset")
        }
        parameters { edge =>
          val p = edge(pulse)
          Right(DitDahSocTimebaseParameter(p.clockHz.getOrElse(cfg.clockHz), p.targetHz, cfg.enableFormalLayers))
        }
        (clock = clock, reset = reset, pulse = pulse)
      }

      val cpu = generator(cpuDef)(using name = "e1_cpu") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = outward(Axi4LiteProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(liteShape, Axi4LiteProtocol.MasterFacts(cf, rf)))
            case _ => Left("DitDahE1 AXI4-Lite requires bound clock and reset")
        }
        val msip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val mtip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val meip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val status = outward(E1StatusProtocol).derive(clock) { c =>
          c.facts.toRight("DitDahE1 status requires clock").map(cf => Endpoint(E1StatusProtocol.Shape(cpuParam.hasExtendedStatus), E1StatusProtocol.Facts(cf)))
        }
        val jtag = if cpuParam.enableJtag then
          jtagClkOpt.map { jClk =>
            inward(JtagProtocol).fixed(
              Endpoint(
                JtagProtocol.Shape(irLength = 5),
                JtagProtocol.TargetFacts(jClk, cpuParam.jtagIdcode, maxTckHz = Some(cfg.clockHz / 4L))
              )
            )
          }
        else None
        val systemReset = Option.when(cpuParam.enableJtag)(
          outward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        )
        parameters { _ => Right(cpuParam) }
        (clock = clock, reset = reset, axi = axi, msip = msip, mtip = mtip, meip = meip, status = status, jtag = jtag, systemReset = systemReset)
      }

      val xbar = generator(xbarDef)(using name = "e1_xbar") {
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

      val sram = generator(sramDef)(using name = "e1_sram") {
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

      val clint = generator(clintDef)(using name = "e1_clint") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val timeTick = inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, cfg.timebaseHz)))
        val axi = inward(Axi4LiteProtocol).fixed(
          Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(cfg.clintRegion)))
        )
        val msip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("E1 CLINT msip requires bound clock and reset")
        }
        val mtip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("E1 CLINT mtip requires bound clock and reset")
        }
        val timeValue = outward(TimeValueProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), TimeValueProtocol.Facts(cf, rf)))
            case _ => Left("E1 CLINT timeValue requires bound clock and reset")
        }
        parameters { _ =>
          Right(DitDahClintTimer32Parameter(baseAddress = cfg.clintRegion.base.toLong, enableFormalLayers = cfg.enableFormalLayers))
        }
        (clock = clock, reset = reset, timeTick = timeTick, axi = axi, msip = msip, mtip = mtip, timeValue = timeValue)
      }

      val timeSink = generator(timeSinkDef)(using name = "e1_time_sink") {
        val in = inward(TimeValueProtocol).fixed(Endpoint((), TimeValueProtocol.Facts(sysClk, sysRst)))
        parameters { _ => Right(DitDahTimeValueSinkParameter()) }
        (in = in)
      }

      val bridge = generator(bridgeDef)(using name = "e1_uart_bridge") {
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

      val uart = generator(uartDef)(using name = "e1_uart") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(
          Endpoint(uartAxiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(cfg.uartRegion), maxBurstLen = 256))
        )
        val serial = outward(UartProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) =>
              Right(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, flowControl = false), UartProtocol.DeviceFacts(cf, rf, cfg.baudRate, oversample = 16)))
            case _ => Left("E1 UART requires bound clock and reset")
        }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("E1 UART IRQ requires bound clock and reset")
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
      timeSink.in    <-- clint.timeValue

      cpu.systemReset.foreach { sr =>
        val rstSink = generator(rstSinkDef)(using name = "e1_sys_rst_sink") {
          val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
          parameters { _ => Right(DitDahResetSinkParameter()) }
          (in = in)
        }
        rstSink.in <-- sr
      }

      val clockB = clkDist.in.boundary(Endpoint((), sysClk))(using name = "clock")
      val resetB = rstDist.in.boundary(Endpoint(rstShape, sysRst))(using name = "reset")
      val uartB = uart.serial.boundary(
        Endpoint(UartProtocol.Shape(8, UartParity.None, 1, flowControl = false), UartProtocol.PeerFacts(cfg.baudRate))
      )(using name = "uart1")
      val statusB = cpu.status.boundary(Endpoint(E1StatusProtocol.Shape(cpuParam.hasExtendedStatus), E1StatusProtocol.Facts(sysClk)))(using name = "status")
      val jtagB = (cpu.jtag, jtagClkOpt) match
        case (Some(j), Some(jClk)) =>
          Vector(j.boundary(Endpoint(JtagProtocol.Shape(irLength = 5), JtagProtocol.ControllerFacts(jClk)))(using name = "jtag"))
        case _ => Vector.empty

      McuE1Ports(clockB, resetB, uartB, statusB, jtagB)
    }
    (w, () => clkInOpt, () => rstInOpt, () => jtagInOpt)

  def build(cfg: McuE1Config): Wrapper[McuE1Ports] =
    buildCore(cfg, standalone = true)._1
