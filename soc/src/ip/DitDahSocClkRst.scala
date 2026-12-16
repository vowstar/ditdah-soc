// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc.ip

import com.vowstar.ditdah.protocol.{ClockBundle, PulseBundle, ResetBundle}
import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{*, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*
import upickle.default.ReadWriter

// ---------------------------------------------------------------------------
// 1. DitDahSocClkDist: SoC clock fanout distributor
// ---------------------------------------------------------------------------

case class DitDahSocClkDistParameter(
  frequencyHz: Long = 40000000L
) extends Parameter derives ReadWriter:
  require(frequencyHz > 0L, s"clock frequency must be positive, got $frequencyHz")

class DitDahSocClkDistLayers(parameter: DitDahSocClkDistParameter) extends LayerInterface(parameter):
  def layers = Seq.empty

class DitDahSocClkDistProbe(parameter: DitDahSocClkDistParameter)
    extends DVBundle[DitDahSocClkDistParameter, DitDahSocClkDistLayers](parameter)

class DitDahSocClkDistIO(parameter: DitDahSocClkDistParameter) extends HWBundle(parameter):
  val in       = Flipped(new ClockBundle)
  val a1       = Aligned(new ClockBundle)
  val e1       = Aligned(new ClockBundle)
  val e2       = Aligned(new ClockBundle)
  val bridge   = Aligned(new ClockBundle)
  val timebase = Aligned(new ClockBundle)

@generator
object DitDahSocClkDist
    extends Generator[
      DitDahSocClkDistParameter,
      DitDahSocClkDistLayers,
      DitDahSocClkDistIO,
      DitDahSocClkDistProbe
    ]:
  override def moduleName(parameter: DitDahSocClkDistParameter): String = "DitDahSocClkDist"

  def architecture(parameter: DitDahSocClkDistParameter) =
    val io = summon[Interface[DitDahSocClkDistIO]]
    io.a1 :<= io.in
    io.e1 :<= io.in
    io.e2 :<= io.in
    io.bridge :<= io.in
    io.timebase :<= io.in

// ---------------------------------------------------------------------------
// 2. DitDahSocRstDist: SoC reset fanout distributor with optional per-domain gating
// ---------------------------------------------------------------------------

case class DitDahSocRstDistParameter(
  activeHigh: Boolean = true,
  synchronous: Boolean = true,
  enableDomainIsolate: Boolean = false
) extends Parameter derives ReadWriter

class DitDahSocRstDistLayers(parameter: DitDahSocRstDistParameter) extends LayerInterface(parameter):
  def layers = Seq.empty

class DitDahSocRstDistProbe(parameter: DitDahSocRstDistParameter)
    extends DVBundle[DitDahSocRstDistParameter, DitDahSocRstDistLayers](parameter)

class DitDahSocRstDistIO(parameter: DitDahSocRstDistParameter) extends HWBundle(parameter):
  val in       = Flipped(new ResetBundle)
  val a1Domain = Option.when(parameter.enableDomainIsolate)(Flipped(new ResetBundle))
  val e1Domain = Option.when(parameter.enableDomainIsolate)(Flipped(new ResetBundle))
  val e2Domain = Option.when(parameter.enableDomainIsolate)(Flipped(new ResetBundle))
  val a1       = Aligned(new ResetBundle)
  val e1       = Aligned(new ResetBundle)
  val e2       = Aligned(new ResetBundle)
  val bridge   = Aligned(new ResetBundle)
  val timebase = Aligned(new ResetBundle)

@generator
object DitDahSocRstDist
    extends Generator[
      DitDahSocRstDistParameter,
      DitDahSocRstDistLayers,
      DitDahSocRstDistIO,
      DitDahSocRstDistProbe
    ]:
  override def moduleName(parameter: DitDahSocRstDistParameter): String = "DitDahSocRstDist"

  def architecture(parameter: DitDahSocRstDistParameter) =
    val io = summon[Interface[DitDahSocRstDistIO]]
    if parameter.enableDomainIsolate then
      io.a1.reset := (io.in.reset.asBool | io.a1Domain.get.reset.asBool).asReset
      io.e1.reset := (io.in.reset.asBool | io.e1Domain.get.reset.asBool).asReset
      io.e2.reset := (io.in.reset.asBool | io.e2Domain.get.reset.asBool).asReset
    else
      io.a1 :<= io.in
      io.e1 :<= io.in
      io.e2 :<= io.in
    io.bridge :<= io.in
    io.timebase :<= io.in

// ---------------------------------------------------------------------------
// 3. DitDahSocTimebase: Parameterized timebase divider with Formal DV layers
// ---------------------------------------------------------------------------

case class DitDahSocTimebaseParameter(
  clockHz: Long = 40000000L,
  targetHz: Long = 1000000L,
  enableFormalLayers: Boolean = false,
  enableExtTick: Boolean = false
) extends Parameter derives ReadWriter:
  require(clockHz > 0L && targetHz > 0L && clockHz >= targetHz, s"invalid timebase ratio $clockHz / $targetHz")
  require(clockHz / targetHz <= Int.MaxValue.toLong, s"timebase divider overflow: $clockHz / $targetHz")
  def divisor: Int = math.max(1L, clockHz / targetHz).toInt

class DitDahSocTimebaseLayers(parameter: DitDahSocTimebaseParameter) extends LayerInterface(parameter):
  def layers = if parameter.enableFormalLayers then Seq(DitDahSocLayerSchema.formalLayer) else Seq.empty

class DitDahSocTimebaseProbe(parameter: DitDahSocTimebaseParameter)
    extends DVBundle[DitDahSocTimebaseParameter, DitDahSocTimebaseLayers](parameter)

class DitDahSocTimebaseIO(parameter: DitDahSocTimebaseParameter) extends HWBundle(parameter):
  val clock   = Flipped(new ClockBundle)
  val reset   = Flipped(new ResetBundle)
  val extTick = Option.when(parameter.enableExtTick)(Flipped(new PulseBundle))
  val extSel  = Option.when(parameter.enableExtTick)(Flipped(new PulseBundle))
  val pulse   = Aligned(new PulseBundle)

@generator
object DitDahSocTimebase
    extends Generator[
      DitDahSocTimebaseParameter,
      DitDahSocTimebaseLayers,
      DitDahSocTimebaseIO,
      DitDahSocTimebaseProbe
    ]:
  override def moduleName(parameter: DitDahSocTimebaseParameter): String =
    if parameter.enableExtTick then "DitDahSocTimebaseMux" else "DitDahSocTimebase"

  def architecture(parameter: DitDahSocTimebaseParameter) =
    val io = summon[Interface[DitDahSocTimebaseIO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val div = parameter.divisor
    val internalTick = Wire(Bool())
    if div <= 1 then
      internalTick := true.B
    else
      val divW = math.max(1, 32 - Integer.numberOfLeadingZeros(div - 1))
      val maxCnt = (div - 1).U(divW)
      val cnt = RegInit(0.U(divW))
      val tick = RegInit(false.B)
      when(cnt === maxCnt) {
        cnt := 0.U(divW)
        tick := true.B
      }.otherwise {
        cnt := (cnt + 1.U(divW)).asBits.bits(divW - 1, 0).asUInt
        tick := false.B
      }
      internalTick := tick

      DitDahSocFormal.safety(parameter.enableFormalLayers):
        DitDahSocFormal.assertActive(cnt <= maxCnt, "timebase_cnt_bounded")
        DitDahSocFormal.assertActive(!tick | (cnt === 0.U(divW)), "timebase_tick_aligns_zero")

      DitDahSocFormal.cover(parameter.enableFormalLayers):
        DitDahSocFormal.coverActive(tick, "timebase_cover_tick")

    val outTick: Referable[Bool] = (io.extSel, io.extTick) match
      case (Some(sel), Some(ext)) => sel.tick.?(ext.tick, internalTick)
      case _                      => internalTick
    io.pulse.tick := outTick
