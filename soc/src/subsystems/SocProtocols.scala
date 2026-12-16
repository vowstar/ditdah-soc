// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc.subsystems

import com.vowstar.ditdah.protocol.*
import com.vowstar.ditdah.soc.ip.{SerialRxBundle, UartTapByteBundle}
import me.jiuyang.syntheke.*
import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{*, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*
import upickle.default.{ReadWriter, Writer}

object SocStatusProtocol extends Protocol:
  type ClockRef = DomainRef[ClockDomain.type]
  final case class Facts(clock: ClockRef) derives Writer

  type Down = Endpoint[Unit, Facts]
  type Up   = Endpoint[Unit, Facts]
  type Edge = Unit

  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge =
    for d <- down.facts; u <- up.facts do
      check(
        for _ <- d.clock.properties; _ <- u.clock.properties yield d.clock == u.clock,
        s"status clock domain mismatch: ${d.clock} vs ${u.clock}"
      )
    ()

  override def mapDomains(down: Down, up: Up, edge: Edge)(f: DomainMap): (Down, Up, Edge) =
    (down.map(identity, x => Facts(f(x.clock))), up.map(identity, x => Facts(f(x.clock))), edge)

  def portType(edge: Edge): ProtocolInterface.Bundle =
    ProtocolInterface.Bundle(
      Vector(
        ProtocolInterface.Field("trap", ProtocolInterface.Bool),
        ProtocolInterface.Field("busy", ProtocolInterface.Bool),
        ProtocolInterface.Field("sleep", ProtocolInterface.Bool)
      )
    )

object E1StatusProtocol extends Protocol:
  type ClockRef = DomainRef[ClockDomain.type]
  final case class Shape(extended: Boolean = false) derives Writer
  final case class Facts(clock: ClockRef) derives Writer

  type Param = Shape | Unit
  given Writer[Param] = upickle.default.writer[ujson.Value].comap[Param] {
    case s: Shape => upickle.default.writeJs(s)
    case _: Unit  => upickle.default.writeJs(Shape(false))
  }

  type Down = Endpoint[Param, Facts]
  type Up   = Endpoint[Param, Facts]
  type Edge = Boolean

  private def isExtended(p: Param): Boolean = p match
    case s: Shape => s.extended
    case _: Unit  => false

  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge =
    val ext = isExtended(down.params)
    check(ext == isExtended(up.params), s"e1 status shape mismatch: ${down.params} vs ${up.params}")
    for d <- down.facts; u <- up.facts do
      check(
        for _ <- d.clock.properties; _ <- u.clock.properties yield d.clock == u.clock,
        s"e1 status clock domain mismatch: ${d.clock} vs ${u.clock}"
      )
    ext

  override def mapDomains(down: Down, up: Up, edge: Edge)(f: DomainMap): (Down, Up, Edge) =
    (down.map(identity, x => Facts(f(x.clock))), up.map(identity, x => Facts(f(x.clock))), edge)

  def portType(edge: Edge): ProtocolInterface.Bundle =
    val base = Vector(
      ProtocolInterface.Field("trap", ProtocolInterface.Bool),
      ProtocolInterface.Field("busy", ProtocolInterface.Bool),
      ProtocolInterface.Field("sleep", ProtocolInterface.Bool),
      ProtocolInterface.Field("irqPending", ProtocolInterface.Bool)
    )
    val extra = if edge then
      Vector(
        ProtocolInterface.Field("halted", ProtocolInterface.Bool),
        ProtocolInterface.Field("lockup", ProtocolInterface.Bool),
        ProtocolInterface.Field("debugWake", ProtocolInterface.Bool)
      )
    else Vector.empty
    ProtocolInterface.Bundle(base ++ extra)

// ---------------------------------------------------------------------------
// MPW tapeout bundles and protocols (DFT, bring-up, Q-Channel, extended status)
// ---------------------------------------------------------------------------

class SocDftBundle extends Bundle:
  val testMode:    BundleField[Bool] = Aligned(Bool())
  val scanEnable:  BundleField[Bool] = Aligned(Bool())
  val clockBypass: BundleField[Bool] = Aligned(Bool())

class SocBringupBundle extends Bundle:
  val bootSel:      BundleField[Bool] = Aligned(Bool())
  val rtcSel:       BundleField[Bool] = Aligned(Bool())
  val resethaltreq: BundleField[Bool] = Aligned(Bool())
  val nmi:          BundleField[Bool] = Aligned(Bool())

class SocPowerQChannelBundle extends Bundle:
  val qreqn:       BundleField[Bool] = Flipped(Bool())
  val qacceptn:    BundleField[Bool] = Aligned(Bool())
  val qdeny:       BundleField[Bool] = Aligned(Bool())
  val qactive:     BundleField[Bool] = Aligned(Bool())
  val clockGateEn: BundleField[Bool] = Aligned(Bool())

class SocA1StatusBundle extends Bundle:
  val trap:   BundleField[Bool] = Aligned(Bool())
  val busy:   BundleField[Bool] = Aligned(Bool())
  val sleep:  BundleField[Bool] = Aligned(Bool())
  val halted: BundleField[Bool] = Aligned(Bool())
  val err:    BundleField[Bool] = Aligned(Bool())

class SocE1MpwStatusBundle extends Bundle:
  val trap:       BundleField[Bool] = Aligned(Bool())
  val busy:       BundleField[Bool] = Aligned(Bool())
  val sleep:      BundleField[Bool] = Aligned(Bool())
  val irqPending: BundleField[Bool] = Aligned(Bool())
  val halted:     BundleField[Bool] = Aligned(Bool())
  val err:        BundleField[Bool] = Aligned(Bool())
  val debugWake:  BundleField[Bool] = Aligned(Bool())

class SocE2MpwStatusBundle extends Bundle:
  val trap:      BundleField[Bool] = Aligned(Bool())
  val busy:      BundleField[Bool] = Aligned(Bool())
  val sleep:     BundleField[Bool] = Aligned(Bool())
  val halted:    BundleField[Bool] = Aligned(Bool())
  val err:       BundleField[Bool] = Aligned(Bool())
  val debugWake: BundleField[Bool] = Aligned(Bool())

object SocDftProtocol extends Protocol:
  type Down = Endpoint[Unit, Unit]
  type Up   = Endpoint[Unit, Unit]
  type Edge = Unit
  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge = ()
  def portType(edge: Edge): ProtocolInterface.Bundle =
    ProtocolInterface.Bundle(
      Vector(
        ProtocolInterface.Field("testMode", ProtocolInterface.Bool),
        ProtocolInterface.Field("scanEnable", ProtocolInterface.Bool),
        ProtocolInterface.Field("clockBypass", ProtocolInterface.Bool)
      )
    )

object SocBringupProtocol extends Protocol:
  type ClockRef = DomainRef[ClockDomain.type]
  final case class Facts(clock: ClockRef) derives Writer
  type Down = Endpoint[Unit, Facts]
  type Up   = Endpoint[Unit, Facts]
  type Edge = Unit
  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge =
    for d <- down.facts; u <- up.facts do
      check(
        for _ <- d.clock.properties; _ <- u.clock.properties yield d.clock == u.clock,
        s"bringup clock domain mismatch: ${d.clock} vs ${u.clock}"
      )
    ()
  override def mapDomains(down: Down, up: Up, edge: Edge)(f: DomainMap): (Down, Up, Edge) =
    (down.map(identity, x => Facts(f(x.clock))), up.map(identity, x => Facts(f(x.clock))), edge)
  def portType(edge: Edge): ProtocolInterface.Bundle =
    ProtocolInterface.Bundle(
      Vector(
        ProtocolInterface.Field("bootSel", ProtocolInterface.Bool),
        ProtocolInterface.Field("rtcSel", ProtocolInterface.Bool),
        ProtocolInterface.Field("resethaltreq", ProtocolInterface.Bool),
        ProtocolInterface.Field("nmi", ProtocolInterface.Bool)
      )
    )

object SocPowerQChannelProtocol extends Protocol:
  type ClockRef = DomainRef[ClockDomain.type]
  final case class Facts(clock: ClockRef) derives Writer
  type Down = Endpoint[Unit, Facts]
  type Up   = Endpoint[Unit, Facts]
  type Edge = Unit
  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge =
    for d <- down.facts; u <- up.facts do
      check(
        for _ <- d.clock.properties; _ <- u.clock.properties yield d.clock == u.clock,
        s"power qchannel clock domain mismatch: ${d.clock} vs ${u.clock}"
      )
    ()
  override def mapDomains(down: Down, up: Up, edge: Edge)(f: DomainMap): (Down, Up, Edge) =
    (down.map(identity, x => Facts(f(x.clock))), up.map(identity, x => Facts(f(x.clock))), edge)
  def portType(edge: Edge): ProtocolInterface.Bundle =
    ProtocolInterface.Bundle(
      Vector(
        ProtocolInterface.Field("qreqn", ProtocolInterface.Bool, flipped = true),
        ProtocolInterface.Field("qacceptn", ProtocolInterface.Bool),
        ProtocolInterface.Field("qdeny", ProtocolInterface.Bool),
        ProtocolInterface.Field("qactive", ProtocolInterface.Bool),
        ProtocolInterface.Field("clockGateEn", ProtocolInterface.Bool)
      )
    )

object SocA1StatusProtocol extends Protocol:
  type ClockRef = DomainRef[ClockDomain.type]
  final case class Facts(clock: ClockRef) derives Writer
  type Down = Endpoint[Unit, Facts]
  type Up   = Endpoint[Unit, Facts]
  type Edge = Unit
  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge =
    for d <- down.facts; u <- up.facts do
      check(
        for _ <- d.clock.properties; _ <- u.clock.properties yield d.clock == u.clock,
        s"a1 status clock domain mismatch: ${d.clock} vs ${u.clock}"
      )
    ()
  override def mapDomains(down: Down, up: Up, edge: Edge)(f: DomainMap): (Down, Up, Edge) =
    (down.map(identity, x => Facts(f(x.clock))), up.map(identity, x => Facts(f(x.clock))), edge)
  def portType(edge: Edge): ProtocolInterface.Bundle =
    ProtocolInterface.Bundle(
      Vector(
        ProtocolInterface.Field("trap", ProtocolInterface.Bool),
        ProtocolInterface.Field("busy", ProtocolInterface.Bool),
        ProtocolInterface.Field("sleep", ProtocolInterface.Bool),
        ProtocolInterface.Field("halted", ProtocolInterface.Bool),
        ProtocolInterface.Field("err", ProtocolInterface.Bool)
      )
    )

object SocE1MpwStatusProtocol extends Protocol:
  type ClockRef = DomainRef[ClockDomain.type]
  final case class Facts(clock: ClockRef) derives Writer
  type Down = Endpoint[Unit, Facts]
  type Up   = Endpoint[Unit, Facts]
  type Edge = Unit
  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge =
    for d <- down.facts; u <- up.facts do
      check(
        for _ <- d.clock.properties; _ <- u.clock.properties yield d.clock == u.clock,
        s"e1 mpw status clock domain mismatch: ${d.clock} vs ${u.clock}"
      )
    ()
  override def mapDomains(down: Down, up: Up, edge: Edge)(f: DomainMap): (Down, Up, Edge) =
    (down.map(identity, x => Facts(f(x.clock))), up.map(identity, x => Facts(f(x.clock))), edge)
  def portType(edge: Edge): ProtocolInterface.Bundle =
    ProtocolInterface.Bundle(
      Vector(
        ProtocolInterface.Field("trap", ProtocolInterface.Bool),
        ProtocolInterface.Field("busy", ProtocolInterface.Bool),
        ProtocolInterface.Field("sleep", ProtocolInterface.Bool),
        ProtocolInterface.Field("irqPending", ProtocolInterface.Bool),
        ProtocolInterface.Field("halted", ProtocolInterface.Bool),
        ProtocolInterface.Field("err", ProtocolInterface.Bool),
        ProtocolInterface.Field("debugWake", ProtocolInterface.Bool)
      )
    )

object SocE2MpwStatusProtocol extends Protocol:
  type ClockRef = DomainRef[ClockDomain.type]
  final case class Facts(clock: ClockRef) derives Writer
  type Down = Endpoint[Unit, Facts]
  type Up   = Endpoint[Unit, Facts]
  type Edge = Unit
  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge =
    for d <- down.facts; u <- up.facts do
      check(
        for _ <- d.clock.properties; _ <- u.clock.properties yield d.clock == u.clock,
        s"e2 mpw status clock domain mismatch: ${d.clock} vs ${u.clock}"
      )
    ()
  override def mapDomains(down: Down, up: Up, edge: Edge)(f: DomainMap): (Down, Up, Edge) =
    (down.map(identity, x => Facts(f(x.clock))), up.map(identity, x => Facts(f(x.clock))), edge)
  def portType(edge: Edge): ProtocolInterface.Bundle =
    ProtocolInterface.Bundle(
      Vector(
        ProtocolInterface.Field("trap", ProtocolInterface.Bool),
        ProtocolInterface.Field("busy", ProtocolInterface.Bool),
        ProtocolInterface.Field("sleep", ProtocolInterface.Bool),
        ProtocolInterface.Field("halted", ProtocolInterface.Bool),
        ProtocolInterface.Field("err", ProtocolInterface.Bool),
        ProtocolInterface.Field("debugWake", ProtocolInterface.Bool)
      )
    )

object SerialRxProtocol extends Protocol:
  type ClockRef = DomainRef[ClockDomain.type]
  type ResetRef = DomainRef[ResetDomain.type]
  final case class Facts(clock: ClockRef, reset: ResetRef, baudRate: Int) derives Writer

  type Down = Endpoint[Unit, Facts]
  type Up   = Endpoint[Unit, Facts]
  type Edge = Unit

  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge =
    for d <- down.facts; u <- up.facts do
      check(
        for _ <- d.clock.properties; _ <- u.clock.properties yield d.clock == u.clock,
        s"serial rx tap clock domain mismatch: ${d.clock} vs ${u.clock}"
      )
      check(
        for _ <- d.reset.properties; _ <- u.reset.properties yield d.reset == u.reset,
        s"serial rx tap reset domain mismatch: ${d.reset} vs ${u.reset}"
      )
      check(d.baudRate == u.baudRate, s"serial rx tap baud mismatch: ${d.baudRate} vs ${u.baudRate}")
    ()

  override def mapDomains(down: Down, up: Up, edge: Edge)(f: DomainMap): (Down, Up, Edge) =
    (
      down.map(identity, x => x.copy(clock = f(x.clock), reset = f(x.reset))),
      up.map(identity, x => x.copy(clock = f(x.clock), reset = f(x.reset))),
      edge
    )

  def portType(edge: Edge): ProtocolInterface.Bundle =
    ProtocolInterface.Bundle(Vector(ProtocolInterface.Field("rx", ProtocolInterface.Bool)))

object UartTapByteProtocol extends Protocol:
  type ClockRef = DomainRef[ClockDomain.type]
  type ResetRef = DomainRef[ResetDomain.type]
  final case class Facts(clock: ClockRef, reset: ResetRef) derives Writer

  type Down = Endpoint[Unit, Facts]
  type Up   = Endpoint[Unit, Facts]
  type Edge = Unit

  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge =
    for d <- down.facts; u <- up.facts do
      check(
        for _ <- d.clock.properties; _ <- u.clock.properties yield d.clock == u.clock,
        s"uart tap byte clock domain mismatch: ${d.clock} vs ${u.clock}"
      )
      check(
        for _ <- d.reset.properties; _ <- u.reset.properties yield d.reset == u.reset,
        s"uart tap byte reset domain mismatch: ${d.reset} vs ${u.reset}"
      )
    ()

  override def mapDomains(down: Down, up: Up, edge: Edge)(f: DomainMap): (Down, Up, Edge) =
    (
      down.map(identity, x => x.copy(clock = f(x.clock), reset = f(x.reset))),
      up.map(identity, x => x.copy(clock = f(x.clock), reset = f(x.reset))),
      edge
    )

  def portType(edge: Edge): ProtocolInterface.Bundle =
    ProtocolInterface.Bundle(
      Vector(
        ProtocolInterface.Field("valid", ProtocolInterface.Bool),
        ProtocolInterface.Field("data", ProtocolInterface.UInt(8))
      )
    )

// ---------------------------------------------------------------------------
// Generic fanout clock/reset and UART tap helpers (pure Zaozi)
// ---------------------------------------------------------------------------

case class DitDahFanoutClkParameter(frequencyHz: Long = 40000000L, outputs: Int = 8)
    extends Parameter derives ReadWriter:
  require(frequencyHz > 0L && outputs >= 1 && outputs <= 8)

class DitDahFanoutClkLayers(p: DitDahFanoutClkParameter) extends LayerInterface(p):
  def layers = Seq.empty
class DitDahFanoutClkProbe(p: DitDahFanoutClkParameter)
    extends DVBundle[DitDahFanoutClkParameter, DitDahFanoutClkLayers](p)

class DitDahFanoutClkIO(p: DitDahFanoutClkParameter) extends HWBundle(p):
  val in = Flipped(new ClockBundle)
  val o0 = Aligned(new ClockBundle)
  val o1 = Option.when(p.outputs >= 2)(Aligned(new ClockBundle))
  val o2 = Option.when(p.outputs >= 3)(Aligned(new ClockBundle))
  val o3 = Option.when(p.outputs >= 4)(Aligned(new ClockBundle))
  val o4 = Option.when(p.outputs >= 5)(Aligned(new ClockBundle))
  val o5 = Option.when(p.outputs >= 6)(Aligned(new ClockBundle))
  val o6 = Option.when(p.outputs >= 7)(Aligned(new ClockBundle))
  val o7 = Option.when(p.outputs >= 8)(Aligned(new ClockBundle))

@generator
object DitDahFanoutClk
    extends Generator[DitDahFanoutClkParameter, DitDahFanoutClkLayers, DitDahFanoutClkIO, DitDahFanoutClkProbe]:
  override def moduleName(p: DitDahFanoutClkParameter): String = s"DitDahFanoutClk${p.outputs}"
  def architecture(p: DitDahFanoutClkParameter) =
    val io = summon[Interface[DitDahFanoutClkIO]]
    io.o0 :<= io.in
    io.o1.foreach(_ :<= io.in)
    io.o2.foreach(_ :<= io.in)
    io.o3.foreach(_ :<= io.in)
    io.o4.foreach(_ :<= io.in)
    io.o5.foreach(_ :<= io.in)
    io.o6.foreach(_ :<= io.in)
    io.o7.foreach(_ :<= io.in)

case class DitDahFanoutRstParameter(activeHigh: Boolean = true, synchronous: Boolean = true, outputs: Int = 8)
    extends Parameter derives ReadWriter:
  require(outputs >= 1 && outputs <= 8)

class DitDahFanoutRstLayers(p: DitDahFanoutRstParameter) extends LayerInterface(p):
  def layers = Seq.empty
class DitDahFanoutRstProbe(p: DitDahFanoutRstParameter)
    extends DVBundle[DitDahFanoutRstParameter, DitDahFanoutRstLayers](p)

class DitDahFanoutRstIO(p: DitDahFanoutRstParameter) extends HWBundle(p):
  val in = Flipped(new ResetBundle)
  val o0 = Aligned(new ResetBundle)
  val o1 = Option.when(p.outputs >= 2)(Aligned(new ResetBundle))
  val o2 = Option.when(p.outputs >= 3)(Aligned(new ResetBundle))
  val o3 = Option.when(p.outputs >= 4)(Aligned(new ResetBundle))
  val o4 = Option.when(p.outputs >= 5)(Aligned(new ResetBundle))
  val o5 = Option.when(p.outputs >= 6)(Aligned(new ResetBundle))
  val o6 = Option.when(p.outputs >= 7)(Aligned(new ResetBundle))
  val o7 = Option.when(p.outputs >= 8)(Aligned(new ResetBundle))

@generator
object DitDahFanoutRst
    extends Generator[DitDahFanoutRstParameter, DitDahFanoutRstLayers, DitDahFanoutRstIO, DitDahFanoutRstProbe]:
  override def moduleName(p: DitDahFanoutRstParameter): String = s"DitDahFanoutRst${p.outputs}"
  def architecture(p: DitDahFanoutRstParameter) =
    val io = summon[Interface[DitDahFanoutRstIO]]
    io.o0 :<= io.in
    io.o1.foreach(_ :<= io.in)
    io.o2.foreach(_ :<= io.in)
    io.o3.foreach(_ :<= io.in)
    io.o4.foreach(_ :<= io.in)
    io.o5.foreach(_ :<= io.in)
    io.o6.foreach(_ :<= io.in)
    io.o7.foreach(_ :<= io.in)

case class DitDahUartTeeParameter(baudRate: Int = 115200) extends Parameter derives ReadWriter

class DitDahUartTeeLayers(p: DitDahUartTeeParameter) extends LayerInterface(p):
  def layers = Seq.empty
class DitDahUartTeeProbe(p: DitDahUartTeeParameter)
    extends DVBundle[DitDahUartTeeParameter, DitDahUartTeeLayers](p)

class DitDahUartTeeIO(p: DitDahUartTeeParameter) extends HWBundle(p):
  val in  = Flipped(new UartSerialBundle(flowControl = false))
  val out = Aligned(new UartSerialBundle(flowControl = false))
  val tap = Aligned(new SerialRxBundle)

@generator
object DitDahUartTee
    extends Generator[DitDahUartTeeParameter, DitDahUartTeeLayers, DitDahUartTeeIO, DitDahUartTeeProbe]:
  override def moduleName(p: DitDahUartTeeParameter): String = "DitDahUartTee"
  def architecture(p: DitDahUartTeeParameter) =
    val io = summon[Interface[DitDahUartTeeIO]]
    io.out.tx := io.in.tx
    io.in.rx  := io.out.rx
    io.tap.rx := io.in.tx

case class DitDahUartTapTieOffParameter(dummy: Int = 0) extends Parameter derives ReadWriter

class DitDahUartTapTieOffLayers(p: DitDahUartTapTieOffParameter) extends LayerInterface(p):
  def layers = Seq.empty
class DitDahUartTapTieOffProbe(p: DitDahUartTapTieOffParameter)
    extends DVBundle[DitDahUartTapTieOffParameter, DitDahUartTapTieOffLayers](p)

class DitDahUartTapTieOffIO(p: DitDahUartTapTieOffParameter) extends HWBundle(p):
  val ch0 = Aligned(new UartTapByteBundle)
  val ch1 = Aligned(new UartTapByteBundle)

@generator
object DitDahUartTapTieOff
    extends Generator[DitDahUartTapTieOffParameter, DitDahUartTapTieOffLayers, DitDahUartTapTieOffIO, DitDahUartTapTieOffProbe]:
  override def moduleName(p: DitDahUartTapTieOffParameter): String = "DitDahUartTapTieOff"
  def architecture(p: DitDahUartTapTieOffParameter) =
    val io = summon[Interface[DitDahUartTapTieOffIO]]
    io.ch0.valid := false.B
    io.ch0.data  := 0.U(8)
    io.ch1.valid := false.B
    io.ch1.data  := 0.U(8)

case class DitDahTimeValueSinkParameter(dummy: Int = 0) extends Parameter derives ReadWriter

class DitDahTimeValueSinkLayers(p: DitDahTimeValueSinkParameter) extends LayerInterface(p):
  def layers = Seq.empty
class DitDahTimeValueSinkProbe(p: DitDahTimeValueSinkParameter)
    extends DVBundle[DitDahTimeValueSinkParameter, DitDahTimeValueSinkLayers](p)

class DitDahTimeValueSinkIO(p: DitDahTimeValueSinkParameter) extends HWBundle(p):
  val in = Flipped(new TimeValueBundle)

@generator
object DitDahTimeValueSink
    extends Generator[DitDahTimeValueSinkParameter, DitDahTimeValueSinkLayers, DitDahTimeValueSinkIO, DitDahTimeValueSinkProbe]:
  override def moduleName(p: DitDahTimeValueSinkParameter): String = "DitDahTimeValueSink"
  def architecture(p: DitDahTimeValueSinkParameter) =
    val _ = summon[Interface[DitDahTimeValueSinkIO]]

case class DitDahResetSinkParameter(dummy: Int = 0) extends Parameter derives ReadWriter
class DitDahResetSinkLayers(p: DitDahResetSinkParameter) extends LayerInterface(p):
  def layers = Seq.empty
class DitDahResetSinkProbe(p: DitDahResetSinkParameter)
    extends DVBundle[DitDahResetSinkParameter, DitDahResetSinkLayers](p)
class DitDahResetSinkIO(p: DitDahResetSinkParameter) extends HWBundle(p):
  val in = Flipped(new ResetBundle)

@generator
object DitDahResetSink
    extends Generator[DitDahResetSinkParameter, DitDahResetSinkLayers, DitDahResetSinkIO, DitDahResetSinkProbe]:
  override def moduleName(p: DitDahResetSinkParameter): String = "DitDahResetSink"
  def architecture(p: DitDahResetSinkParameter) =
    val _ = summon[Interface[DitDahResetSinkIO]]

case class DitDahResetOrParameter(dummy: Int = 0) extends Parameter derives ReadWriter
class DitDahResetOrLayers(p: DitDahResetOrParameter) extends LayerInterface(p):
  def layers = Seq.empty
class DitDahResetOrProbe(p: DitDahResetOrParameter)
    extends DVBundle[DitDahResetOrParameter, DitDahResetOrLayers](p)
class DitDahResetOrIO(p: DitDahResetOrParameter) extends HWBundle(p):
  val a   = Flipped(new ResetBundle)
  val b   = Flipped(new ResetBundle)
  val out = Aligned(new ResetBundle)

@generator
object DitDahResetOr
    extends Generator[DitDahResetOrParameter, DitDahResetOrLayers, DitDahResetOrIO, DitDahResetOrProbe]:
  override def moduleName(p: DitDahResetOrParameter): String = "DitDahResetOr"
  def architecture(p: DitDahResetOrParameter) =
    val io = summon[Interface[DitDahResetOrIO]]
    io.out.reset := (io.a.reset.asBool | io.b.reset.asBool).asReset

case class DitDahSocDftFanoutParameter(dummy: Int = 0) extends Parameter derives ReadWriter
class DitDahSocDftFanoutLayers(p: DitDahSocDftFanoutParameter) extends LayerInterface(p):
  def layers = Seq.empty
class DitDahSocDftFanoutProbe(p: DitDahSocDftFanoutParameter)
    extends DVBundle[DitDahSocDftFanoutParameter, DitDahSocDftFanoutLayers](p)
class DitDahSocDftFanoutIO(p: DitDahSocDftFanoutParameter) extends HWBundle(p):
  val in = Flipped(new SocDftBundle)
  val o0 = Aligned(new SocDftBundle)
  val o1 = Aligned(new SocDftBundle)
  val o2 = Aligned(new SocDftBundle)

@generator
object DitDahSocDftFanout
    extends Generator[DitDahSocDftFanoutParameter, DitDahSocDftFanoutLayers, DitDahSocDftFanoutIO, DitDahSocDftFanoutProbe]:
  override def moduleName(p: DitDahSocDftFanoutParameter): String = "DitDahSocDftFanout"
  def architecture(p: DitDahSocDftFanoutParameter) =
    val io = summon[Interface[DitDahSocDftFanoutIO]]
    io.o0 :<= io.in
    io.o1 :<= io.in
    io.o2 :<= io.in

case class DitDahSocBringupFanoutParameter(dummy: Int = 0) extends Parameter derives ReadWriter
class DitDahSocBringupFanoutLayers(p: DitDahSocBringupFanoutParameter) extends LayerInterface(p):
  def layers = Seq.empty
class DitDahSocBringupFanoutProbe(p: DitDahSocBringupFanoutParameter)
    extends DVBundle[DitDahSocBringupFanoutParameter, DitDahSocBringupFanoutLayers](p)
class DitDahSocBringupFanoutIO(p: DitDahSocBringupFanoutParameter) extends HWBundle(p):
  val in      = Flipped(new SocBringupBundle)
  val o0      = Aligned(new SocBringupBundle)
  val o1      = Aligned(new SocBringupBundle)
  val o2      = Aligned(new SocBringupBundle)
  val rtcSel0 = Aligned(new PulseBundle)
  val rtcSel1 = Aligned(new PulseBundle)
  val rtcSel2 = Aligned(new PulseBundle)

@generator
object DitDahSocBringupFanout
    extends Generator[DitDahSocBringupFanoutParameter, DitDahSocBringupFanoutLayers, DitDahSocBringupFanoutIO, DitDahSocBringupFanoutProbe]:
  override def moduleName(p: DitDahSocBringupFanoutParameter): String = "DitDahSocBringupFanout"
  def architecture(p: DitDahSocBringupFanoutParameter) =
    val io = summon[Interface[DitDahSocBringupFanoutIO]]
    io.o0 :<= io.in
    io.o1 :<= io.in
    io.o2 :<= io.in
    io.rtcSel0.tick := io.in.rtcSel
    io.rtcSel1.tick := io.in.rtcSel
    io.rtcSel2.tick := io.in.rtcSel

case class DitDahPulseFanout3Parameter(dummy: Int = 0) extends Parameter derives ReadWriter
class DitDahPulseFanout3Layers(p: DitDahPulseFanout3Parameter) extends LayerInterface(p):
  def layers = Seq.empty
class DitDahPulseFanout3Probe(p: DitDahPulseFanout3Parameter)
    extends DVBundle[DitDahPulseFanout3Parameter, DitDahPulseFanout3Layers](p)
class DitDahPulseFanout3IO(p: DitDahPulseFanout3Parameter) extends HWBundle(p):
  val in = Flipped(new PulseBundle)
  val o0 = Aligned(new PulseBundle)
  val o1 = Aligned(new PulseBundle)
  val o2 = Aligned(new PulseBundle)

@generator
object DitDahPulseFanout3
    extends Generator[DitDahPulseFanout3Parameter, DitDahPulseFanout3Layers, DitDahPulseFanout3IO, DitDahPulseFanout3Probe]:
  override def moduleName(p: DitDahPulseFanout3Parameter): String = "DitDahPulseFanout3"
  def architecture(p: DitDahPulseFanout3Parameter) =
    val io = summon[Interface[DitDahPulseFanout3IO]]
    io.o0 :<= io.in
    io.o1 :<= io.in
    io.o2 :<= io.in
