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
  final case class Facts(clock: ClockRef) derives Writer

  type Down = Endpoint[Unit, Facts]
  type Up   = Endpoint[Unit, Facts]
  type Edge = Unit

  def negotiate(down: Down, up: Up, check: Protocol.Check): Edge =
    for d <- down.facts; u <- up.facts do
      check(
        for _ <- d.clock.properties; _ <- u.clock.properties yield d.clock == u.clock,
        s"e1 status clock domain mismatch: ${d.clock} vs ${u.clock}"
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
        ProtocolInterface.Field("irqPending", ProtocolInterface.Bool)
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
