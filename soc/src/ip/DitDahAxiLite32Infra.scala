// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc.ip

import com.vowstar.ditdah.a1.{AxiBundle, AxiParameter, StorageArray}
import com.vowstar.ditdah.protocol.{AddressRange, Axi4LiteBundle, ClockBundle, ResetBundle, given}
import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{*, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*
import org.llvm.mlir.scalalib.capi.ir.Block
import upickle.default.ReadWriter

// ---------------------------------------------------------------------------
// 1. DitDahAxiLiteXbar32: 1-master to 3-slave 32-bit AXI4-Lite crossbar
// ---------------------------------------------------------------------------

case class DitDahAxiLiteXbar32Parameter(
  addressBits: Int = 32,
  dataBits: Int = 32,
  sramRegion: AddressRange = AddressRange("sram", BigInt("00000000", 16), BigInt("00020000", 16)),
  clintRegion: AddressRange = AddressRange("clint", BigInt("02000000", 16), BigInt("00010000", 16)),
  uartRegion: AddressRange = AddressRange("uart", BigInt("10000000", 16), BigInt("00001000", 16)),
  unmappedResp: Int = 3, // 3=DECERR, 2=SLVERR
  enableFormalLayers: Boolean = false
) extends Parameter derives ReadWriter:
  require(addressBits == 32, s"DitDahAxiLiteXbar32 requires 32-bit address, got $addressBits")
  require(dataBits == 32, s"DitDahAxiLiteXbar32 requires 32-bit data, got $dataBits")
  require(unmappedResp == 2 || unmappedResp == 3, s"unmappedResp must be 2 (SLVERR) or 3 (DECERR), got $unmappedResp")
  private val limit = BigInt(1) << addressBits
  private val regions = Vector(sramRegion, clintRegion, uartRegion)
  for r <- regions do
    require(r.size > 0 && r.base >= 0 && r.end <= limit, s"invalid xbar region $r")
  for i <- regions.indices; j <- (i + 1) until regions.size do
    require(!regions(i).overlaps(regions(j)), s"overlapping xbar regions ${regions(i)} and ${regions(j)}")

class DitDahAxiLiteXbar32Layers(parameter: DitDahAxiLiteXbar32Parameter) extends LayerInterface(parameter):
  def layers = if parameter.enableFormalLayers then Seq(DitDahSocLayerSchema.formalLayer) else Seq.empty

class DitDahAxiLiteXbar32Probe(parameter: DitDahAxiLiteXbar32Parameter)
    extends DVBundle[DitDahAxiLiteXbar32Parameter, DitDahAxiLiteXbar32Layers](parameter)

class DitDahAxiLiteXbar32IO(parameter: DitDahAxiLiteXbar32Parameter) extends HWBundle(parameter):
  val clock = Flipped(new ClockBundle)
  val reset = Flipped(new ResetBundle)
  val cpu   = Flipped(new Axi4LiteBundle(parameter.addressBits, parameter.dataBits))
  val sram  = Aligned(new Axi4LiteBundle(parameter.addressBits, parameter.dataBits))
  val clint = Aligned(new Axi4LiteBundle(parameter.addressBits, parameter.dataBits))
  val uart  = Aligned(new Axi4LiteBundle(parameter.addressBits, parameter.dataBits))

@generator
object DitDahAxiLiteXbar32
    extends Generator[
      DitDahAxiLiteXbar32Parameter,
      DitDahAxiLiteXbar32Layers,
      DitDahAxiLiteXbar32IO,
      DitDahAxiLiteXbar32Probe
    ]:
  override def moduleName(parameter: DitDahAxiLiteXbar32Parameter): String = "DitDahAxiLiteXbar32"

  def architecture(parameter: DitDahAxiLiteXbar32Parameter) =
    val io = summon[Interface[DitDahAxiLiteXbar32IO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val errResp = parameter.unmappedResp.U(2)
    val slaves = Seq(io.sram, io.clint, io.uart)
    val regions = Seq(parameter.sramRegion, parameter.clintRegion, parameter.uartRegion)

    def inRange(addr: Referable[UInt], r: AddressRange)(using Block): Referable[Bool] =
      (addr >= r.base.U(32)) & (addr <= (r.end - 1).U(32))

    def decodeTarget(addr: Referable[UInt])(using Block): Wire[UInt] =
      val tgt = Wire(UInt(2))
      tgt := 3.U(2)
      for (r, idx) <- regions.zipWithIndex do
        when(inRange(addr, r)) { tgt := idx.U(2) }
      tgt

    // Write path FSM: 0=W_IDLE, 1=W_ISSUE, 2=W_WAIT_B, 3=W_ERR_B
    val wrState = RegInit(0.U(2))
    val wrTarget = RegInit(3.U(2))
    val awCap = RegInit(false.B)
    val wCap = RegInit(false.B)
    val awDone = RegInit(false.B)
    val wDone = RegInit(false.B)
    val awAddrReg = RegInit(0.U(32))
    val awProtReg = RegInit(0.U(3))
    val wDataReg = RegInit(0.U(32))
    val wStrbReg = RegInit(0.U(4))

    io.cpu.aw.ready := (wrState === 0.U(2)) & !awCap
    io.cpu.w.ready := (wrState === 0.U(2)) & !wCap
    val awFire = io.cpu.aw.valid & io.cpu.aw.ready
    val wFire = io.cpu.w.valid & io.cpu.w.ready

    val selAwReady = Wire(Bool()); selAwReady := false.B
    val selWReady = Wire(Bool()); selWReady := false.B
    val selBValid = Wire(Bool()); selBValid := false.B
    val selBResp = Wire(UInt(2)); selBResp := errResp
    for (s, idx) <- slaves.zipWithIndex do
      when(wrTarget === idx.U(2)) {
        selAwReady := s.aw.ready
        selWReady := s.w.ready
        selBValid := s.b.valid
        selBResp := s.b.bits.resp
      }

    when(wrState === 0.U(2)) {
      val nextAw = awCap | awFire
      val nextW = wCap | wFire
      val effAddr = awFire.?(io.cpu.aw.bits.addr, awAddrReg)
      when(awFire) {
        awAddrReg := io.cpu.aw.bits.addr
        awProtReg := io.cpu.aw.bits.prot
      }
      when(wFire) {
        wDataReg := io.cpu.w.bits.data
        wStrbReg := io.cpu.w.bits.strb
      }
      when(nextAw & nextW) {
        val tgt = decodeTarget(effAddr)
        wrTarget := tgt
        awCap := false.B
        wCap := false.B
        awDone := false.B
        wDone := false.B
        wrState := (tgt === 3.U(2)).?(3.U(2), 1.U(2))
      }.otherwise {
        awCap := nextAw
        wCap := nextW
      }
    }.otherwise {
      when(wrState === 1.U(2)) {
        val awOk = awDone | selAwReady
        val wOk = wDone | selWReady
        awDone := awOk
        wDone := wOk
        when(awOk & wOk) { wrState := 2.U(2) }
      }.otherwise {
        when(wrState === 2.U(2)) {
          when(selBValid & io.cpu.b.ready) { wrState := 0.U(2) }
        }.otherwise {
          when(io.cpu.b.ready) { wrState := 0.U(2) }
        }
      }
    }

    for (s, idx) <- slaves.zipWithIndex do
      s.aw.valid := (wrState === 1.U(2)) & (wrTarget === idx.U(2)) & !awDone
      s.aw.bits.addr := awAddrReg
      s.aw.bits.prot := awProtReg
      s.w.valid := (wrState === 1.U(2)) & (wrTarget === idx.U(2)) & !wDone
      s.w.bits.data := wDataReg
      s.w.bits.strb := wStrbReg
      s.b.ready := (wrState === 2.U(2)) & (wrTarget === idx.U(2)) & io.cpu.b.ready

    io.cpu.b.valid := (wrState === 3.U(2)) | ((wrState === 2.U(2)) & selBValid)
    io.cpu.b.bits.resp := (wrState === 3.U(2)).?(errResp, selBResp)

    // Read path FSM: 0=R_IDLE, 1=R_ISSUE, 2=R_WAIT_R, 3=R_ERR_R
    val rdState = RegInit(0.U(2))
    val rdTarget = RegInit(3.U(2))
    val arAddrReg = RegInit(0.U(32))
    val arProtReg = RegInit(0.U(3))

    io.cpu.ar.ready := rdState === 0.U(2)
    val selArReady = Wire(Bool()); selArReady := false.B
    val selRValid = Wire(Bool()); selRValid := false.B
    val selRData = Wire(UInt(32)); selRData := 0.U(32)
    val selRResp = Wire(UInt(2)); selRResp := errResp
    for (s, idx) <- slaves.zipWithIndex do
      when(rdTarget === idx.U(2)) {
        selArReady := s.ar.ready
        selRValid := s.r.valid
        selRData := s.r.bits.data
        selRResp := s.r.bits.resp
      }

    when(rdState === 0.U(2)) {
      when(io.cpu.ar.valid) {
        val tgt = decodeTarget(io.cpu.ar.bits.addr)
        rdTarget := tgt
        arAddrReg := io.cpu.ar.bits.addr
        arProtReg := io.cpu.ar.bits.prot
        rdState := (tgt === 3.U(2)).?(3.U(2), 1.U(2))
      }
    }.otherwise {
      when(rdState === 1.U(2)) {
        when(selArReady) { rdState := 2.U(2) }
      }.otherwise {
        when(rdState === 2.U(2)) {
          when(selRValid & io.cpu.r.ready) { rdState := 0.U(2) }
        }.otherwise {
          when(io.cpu.r.ready) { rdState := 0.U(2) }
        }
      }
    }

    for (s, idx) <- slaves.zipWithIndex do
      s.ar.valid := (rdState === 1.U(2)) & (rdTarget === idx.U(2))
      s.ar.bits.addr := arAddrReg
      s.ar.bits.prot := arProtReg
      s.r.ready := (rdState === 2.U(2)) & (rdTarget === idx.U(2)) & io.cpu.r.ready

    io.cpu.r.valid := (rdState === 3.U(2)) | ((rdState === 2.U(2)) & selRValid)
    io.cpu.r.bits.data := (rdState === 3.U(2)).?(0.U(32), selRData)
    io.cpu.r.bits.resp := (rdState === 3.U(2)).?(errResp, selRResp)

    DitDahSocFormal.assume(parameter.enableFormalLayers):
      for (s, idx) <- slaves.zipWithIndex do
        DitDahSocFormal.assumeDecoupledStable(
          s.b.valid, s.b.ready, s.b.bits.resp.asBits, 2, s"xbar_assume_s${idx}_b_stable"
        )
        DitDahSocFormal.assumeDecoupledStable(
          s.r.valid, s.r.ready, s.r.bits.data.asBits ## s.r.bits.resp.asBits, 34, s"xbar_assume_s${idx}_r_stable"
        )

    DitDahSocFormal.safety(parameter.enableFormalLayers):
      for i <- slaves.indices; j <- (i + 1) until slaves.size do
        DitDahSocFormal.assertActive(!(slaves(i).aw.valid & slaves(j).aw.valid), s"xbar_aw_onehot_${i}_${j}")
        DitDahSocFormal.assertActive(!(slaves(i).w.valid & slaves(j).w.valid), s"xbar_w_onehot_${i}_${j}")
        DitDahSocFormal.assertActive(!(slaves(i).ar.valid & slaves(j).ar.valid), s"xbar_ar_onehot_${i}_${j}")
      for ((s, r), idx) <- slaves.zip(regions).zipWithIndex do
        DitDahSocFormal.assertActive(!s.aw.valid | inRange(s.aw.bits.addr, r), s"xbar_aw_in_range_$idx")
        DitDahSocFormal.assertActive(!s.ar.valid | inRange(s.ar.bits.addr, r), s"xbar_ar_in_range_$idx")
      DitDahSocFormal.assertDecoupledStable(
        io.cpu.b.valid, io.cpu.b.ready, io.cpu.b.bits.resp.asBits, 2, "xbar_cpu_b_stable"
      )
      DitDahSocFormal.assertDecoupledStable(
        io.cpu.r.valid, io.cpu.r.ready,
        io.cpu.r.bits.data.asBits ## io.cpu.r.bits.resp.asBits, 34, "xbar_cpu_r_stable"
      )

    DitDahSocFormal.cover(parameter.enableFormalLayers):
      DitDahSocFormal.coverActive(io.sram.ar.valid, "xbar_cover_sram_rd")
      DitDahSocFormal.coverActive(io.clint.ar.valid, "xbar_cover_clint_rd")
      DitDahSocFormal.coverActive(io.uart.ar.valid, "xbar_cover_uart_rd")
      DitDahSocFormal.coverActive(rdState === 3.U(2), "xbar_cover_unmapped_rd")
      DitDahSocFormal.coverActive(wrState === 3.U(2), "xbar_cover_unmapped_wr")

// ---------------------------------------------------------------------------
// 2. DitDahAxiLiteToAxi4Bridge: 32-bit AXI4-Lite -> 32/64-bit AXI4 bridge
// ---------------------------------------------------------------------------

case class DitDahAxiLiteToAxi4BridgeParameter(
  liteAddressBits: Int = 32,
  liteDataBits: Int = 32,
  axiAddressBits: Int = 32,
  axiDataBits: Int = 64,
  axiIdBits: Int = 1,
  axiRegionBits: Int = 4,
  enableFormalLayers: Boolean = false
) extends Parameter derives ReadWriter:
  require(liteAddressBits >= 12 && liteAddressBits <= 64, s"liteAddressBits $liteAddressBits out of [12, 64]")
  require(liteDataBits == 32, s"liteDataBits must be 32, got $liteDataBits")
  require(axiAddressBits >= liteAddressBits && axiAddressBits <= 64, s"axiAddressBits $axiAddressBits must be >= liteAddressBits")
  require(axiDataBits == 32 || axiDataBits == 64, s"axiDataBits must be 32 or 64, got $axiDataBits")
  require(axiIdBits >= 1, s"axiIdBits must be positive, got $axiIdBits")
  require(axiRegionBits == 0 || axiRegionBits == 4, s"axiRegionBits must be 0 or 4, got $axiRegionBits")

  def axiParameter: AxiParameter = AxiParameter(axiAddressBits, axiDataBits, axiIdBits, axiRegionBits)

class DitDahAxiLiteToAxi4BridgeLayers(parameter: DitDahAxiLiteToAxi4BridgeParameter) extends LayerInterface(parameter):
  def layers = if parameter.enableFormalLayers then Seq(DitDahSocLayerSchema.formalLayer) else Seq.empty

class DitDahAxiLiteToAxi4BridgeProbe(parameter: DitDahAxiLiteToAxi4BridgeParameter)
    extends DVBundle[DitDahAxiLiteToAxi4BridgeParameter, DitDahAxiLiteToAxi4BridgeLayers](parameter)

class DitDahAxiLiteToAxi4BridgeIO(parameter: DitDahAxiLiteToAxi4BridgeParameter) extends HWBundle(parameter):
  val clock = Flipped(new ClockBundle)
  val reset = Flipped(new ResetBundle)
  val lite  = Flipped(new Axi4LiteBundle(parameter.liteAddressBits, parameter.liteDataBits))
  val axi   = Aligned(new AxiBundle(parameter.axiParameter))

@generator
object DitDahAxiLiteToAxi4Bridge
    extends Generator[
      DitDahAxiLiteToAxi4BridgeParameter,
      DitDahAxiLiteToAxi4BridgeLayers,
      DitDahAxiLiteToAxi4BridgeIO,
      DitDahAxiLiteToAxi4BridgeProbe
    ]:
  override def moduleName(parameter: DitDahAxiLiteToAxi4BridgeParameter): String = "DitDahAxiLiteToAxi4Bridge"

  def architecture(parameter: DitDahAxiLiteToAxi4BridgeParameter) =
    val io = summon[Interface[DitDahAxiLiteToAxi4BridgeIO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val lAddrW = parameter.liteAddressBits
    val aAddrW = parameter.axiAddressBits
    val aDataW = parameter.axiDataBits
    val idW = parameter.axiIdBits
    val beatSize = 2.U(3) // 4-byte beat

    def extAddr(a: Referable[UInt])(using Block): Referable[UInt] =
      if aAddrW == lAddrW then a else (0.B(aAddrW - lAddrW) ## a.asBits).asUInt

    // Write path: capture AW & W so 32->64 lane placement always knows aw.addr[2]
    // States: 0=W_IDLE, 1=W_ISSUE, 2=W_WAIT_B
    val wrState = RegInit(0.U(2))
    val awCap = RegInit(false.B)
    val wCap = RegInit(false.B)
    val awDone = RegInit(false.B)
    val wDone = RegInit(false.B)
    val awAddrReg = RegInit(0.U(lAddrW))
    val awProtReg = RegInit(0.U(3))
    val wDataReg = RegInit(0.U(32))
    val wStrbReg = RegInit(0.U(4))

    io.lite.aw.ready := (wrState === 0.U(2)) & !awCap
    io.lite.w.ready := (wrState === 0.U(2)) & !wCap
    val awFire = io.lite.aw.valid & io.lite.aw.ready
    val wFire = io.lite.w.valid & io.lite.w.ready

    when(wrState === 0.U(2)) {
      val nextAw = awCap | awFire
      val nextW = wCap | wFire
      when(awFire) {
        awAddrReg := io.lite.aw.bits.addr
        awProtReg := io.lite.aw.bits.prot
      }
      when(wFire) {
        wDataReg := io.lite.w.bits.data
        wStrbReg := io.lite.w.bits.strb
      }
      when(nextAw & nextW) {
        awCap := false.B
        wCap := false.B
        awDone := false.B
        wDone := false.B
        wrState := 1.U(2)
      }.otherwise {
        awCap := nextAw
        wCap := nextW
      }
    }.otherwise {
      when(wrState === 1.U(2)) {
        val awOk = awDone | io.axi.aw.ready
        val wOk = wDone | io.axi.w.ready
        awDone := awOk
        wDone := wOk
        when(awOk & wOk) { wrState := 2.U(2) }
      }.otherwise {
        when(io.axi.b.valid & io.lite.b.ready) { wrState := 0.U(2) }
      }
    }

    val wrHighLane = awAddrReg.asBits.bit(2)
    io.axi.aw.valid := (wrState === 1.U(2)) & !awDone
    io.axi.aw.bits.id := 0.U(idW)
    io.axi.aw.bits.addr := extAddr(awAddrReg)
    io.axi.aw.bits.len := 0.U(8)
    io.axi.aw.bits.size := beatSize
    io.axi.aw.bits.burst := 1.U(2)
    io.axi.aw.bits.lock := false.B
    io.axi.aw.bits.cache := 0.U(4)
    io.axi.aw.bits.prot := awProtReg
    io.axi.aw.bits.qos := 0.U(4)
    io.axi.aw.bits.region.foreach(_ := 0.U(parameter.axiRegionBits))

    io.axi.w.valid := (wrState === 1.U(2)) & !wDone
    if aDataW == 64 then
      io.axi.w.bits.data := wrHighLane.?((wDataReg.asBits ## 0.B(32)).asUInt, (0.B(32) ## wDataReg.asBits).asUInt)
      io.axi.w.bits.strb := wrHighLane.?((wStrbReg.asBits ## 0.B(4)).asUInt, (0.B(4) ## wStrbReg.asBits).asUInt)
    else
      io.axi.w.bits.data := wDataReg
      io.axi.w.bits.strb := wStrbReg
    io.axi.w.bits.last := true.B

    io.lite.b.valid := (wrState === 2.U(2)) & io.axi.b.valid
    io.lite.b.bits.resp := io.axi.b.bits.resp
    io.axi.b.ready := (wrState === 2.U(2)) & io.lite.b.ready

    // Read path: track outstanding read + lane bit for 64->32 extraction
    // States: 0=R_IDLE, 1=R_ISSUE, 2=R_WAIT_R
    val rdState = RegInit(0.U(2))
    val arAddrReg = RegInit(0.U(lAddrW))
    val arProtReg = RegInit(0.U(3))

    io.lite.ar.ready := rdState === 0.U(2)
    when(rdState === 0.U(2)) {
      when(io.lite.ar.valid) {
        arAddrReg := io.lite.ar.bits.addr
        arProtReg := io.lite.ar.bits.prot
        rdState := 1.U(2)
      }
    }.otherwise {
      when(rdState === 1.U(2)) {
        when(io.axi.ar.ready) { rdState := 2.U(2) }
      }.otherwise {
        when(io.axi.r.valid & io.lite.r.ready) { rdState := 0.U(2) }
      }
    }

    val rdHighLane = arAddrReg.asBits.bit(2)
    io.axi.ar.valid := rdState === 1.U(2)
    io.axi.ar.bits.id := 0.U(idW)
    io.axi.ar.bits.addr := extAddr(arAddrReg)
    io.axi.ar.bits.len := 0.U(8)
    io.axi.ar.bits.size := beatSize
    io.axi.ar.bits.burst := 1.U(2)
    io.axi.ar.bits.lock := false.B
    io.axi.ar.bits.cache := 0.U(4)
    io.axi.ar.bits.prot := arProtReg
    io.axi.ar.bits.qos := 0.U(4)
    io.axi.ar.bits.region.foreach(_ := 0.U(parameter.axiRegionBits))

    io.lite.r.valid := (rdState === 2.U(2)) & io.axi.r.valid
    if aDataW == 64 then
      io.lite.r.bits.data := rdHighLane.?(io.axi.r.bits.data.asBits.bits(63, 32).asUInt, io.axi.r.bits.data.asBits.bits(31, 0).asUInt)
    else
      io.lite.r.bits.data := io.axi.r.bits.data
    io.lite.r.bits.resp := io.axi.r.bits.resp
    io.axi.r.ready := (rdState === 2.U(2)) & io.lite.r.ready

    DitDahSocFormal.assume(parameter.enableFormalLayers):
      DitDahSocFormal.assumeDecoupledStable(
        io.axi.b.valid, io.axi.b.ready, io.axi.b.bits.id.asBits ## io.axi.b.bits.resp.asBits, idW + 2,
        "l2a_assume_axi_b_stable"
      )
      DitDahSocFormal.assumeDecoupledStable(
        io.axi.r.valid, io.axi.r.ready,
        io.axi.r.bits.id.asBits ## io.axi.r.bits.data.asBits ## io.axi.r.bits.resp.asBits ## io.axi.r.bits.last.asBits,
        idW + aDataW + 3, "l2a_assume_axi_r_stable"
      )

    DitDahSocFormal.safety(parameter.enableFormalLayers):
      DitDahSocFormal.assertActive(!io.axi.aw.valid | (io.axi.aw.bits.len === 0.U(8)), "l2a_aw_single_beat")
      DitDahSocFormal.assertActive(!io.axi.ar.valid | (io.axi.ar.bits.len === 0.U(8)), "l2a_ar_single_beat")
      DitDahSocFormal.assertActive(!io.axi.w.valid | io.axi.w.bits.last, "l2a_w_last_set")
      if aDataW == 64 then
        DitDahSocFormal.assertActive(
          !io.axi.w.valid | wrHighLane.?(io.axi.w.bits.strb.asBits.bits(3, 0) === 0.B(4), io.axi.w.bits.strb.asBits.bits(7, 4) === 0.B(4)),
          "l2a_inactive_lane_strb_zero"
        )
      DitDahSocFormal.assertDecoupledStable(
        io.axi.aw.valid, io.axi.aw.ready, io.axi.aw.bits.addr.asBits ## io.axi.aw.bits.prot.asBits, aAddrW + 3,
        "l2a_axi_aw_stable"
      )
      DitDahSocFormal.assertDecoupledStable(
        io.axi.w.valid, io.axi.w.ready, io.axi.w.bits.data.asBits ## io.axi.w.bits.strb.asBits, aDataW + aDataW / 8,
        "l2a_axi_w_stable"
      )
      DitDahSocFormal.assertDecoupledStable(
        io.axi.ar.valid, io.axi.ar.ready, io.axi.ar.bits.addr.asBits ## io.axi.ar.bits.prot.asBits, aAddrW + 3,
        "l2a_axi_ar_stable"
      )
      DitDahSocFormal.assertDecoupledStable(
        io.lite.b.valid, io.lite.b.ready, io.lite.b.bits.resp.asBits, 2, "l2a_lite_b_stable"
      )
      DitDahSocFormal.assertDecoupledStable(
        io.lite.r.valid, io.lite.r.ready, io.lite.r.bits.data.asBits ## io.lite.r.bits.resp.asBits, 34, "l2a_lite_r_stable"
      )

    DitDahSocFormal.cover(parameter.enableFormalLayers):
      DitDahSocFormal.coverActive(io.axi.w.valid & !wrHighLane, "l2a_cover_wr_lo_lane")
      DitDahSocFormal.coverActive(io.axi.w.valid & wrHighLane, "l2a_cover_wr_hi_lane")
      DitDahSocFormal.coverActive(io.axi.ar.valid & !rdHighLane, "l2a_cover_rd_lo_lane")
      DitDahSocFormal.coverActive(io.axi.ar.valid & rdHighLane, "l2a_cover_rd_hi_lane")

// ---------------------------------------------------------------------------
// 3. DitDahAxiLiteSram32: 32-bit byte-write AXI4-Lite SRAM (BRAM VerilogWrapper or StorageArray)
// ---------------------------------------------------------------------------

case class DitDahByteSram32Parameter(
  words: Int = 32768,
  initHex: String = ""
) extends Parameter derives ReadWriter:
  require(words >= 2 && (words & (words - 1)) == 0, s"words must be power of two >= 2, got $words")
  def addrBits: Int = Integer.numberOfTrailingZeros(words)

class DitDahByteSram32Layers(parameter: DitDahByteSram32Parameter) extends LayerInterface(parameter):
  def layers = Seq.empty

class DitDahByteSram32Probe(parameter: DitDahByteSram32Parameter)
    extends DVBundle[DitDahByteSram32Parameter, DitDahByteSram32Layers](parameter)

class DitDahByteSram32IO(parameter: DitDahByteSram32Parameter) extends HWBundle(parameter):
  val clock = Flipped(Clock())
  val wrEn  = Flipped(Bool())
  val wrIdx = Flipped(UInt(parameter.addrBits))
  val wrData = Flipped(UInt(32))
  val wrStrb = Flipped(UInt(4))
  val rdEn  = Flipped(Bool())
  val rdIdx = Flipped(UInt(parameter.addrBits))
  val rdData = Aligned(UInt(32))

case class DitDahByteSram32VerilogParameter(
  WORDS: Int,
  ADDR_WIDTH: Int,
  INIT_HEX: String
) extends VerilogParameter

@generator
object DitDahByteSram32
    extends VerilogWrapper[
      DitDahByteSram32Parameter,
      DitDahByteSram32Layers,
      DitDahByteSram32IO,
      DitDahByteSram32Probe,
      DitDahByteSram32VerilogParameter
    ]:
  def verilogModuleName(parameter: DitDahByteSram32Parameter): String = "DitDahByteSram32"
  def verilogParameter(parameter: DitDahByteSram32Parameter): DitDahByteSram32VerilogParameter =
    DitDahByteSram32VerilogParameter(parameter.words, parameter.addrBits, parameter.initHex)

case class DitDahAxiLiteSram32Parameter(
  memBytes: Int = 131072,
  initHex: String = "",
  useVerilogMem: Boolean = true,
  enableFormalLayers: Boolean = false
) extends Parameter derives ReadWriter:
  require(memBytes >= 8 && (memBytes % 4) == 0, s"memBytes must be multiple of 4 >= 8, got $memBytes")
  val words: Int = memBytes / 4
  require((words & (words - 1)) == 0, s"word count ($words) must be a power of two")
  val idxBits: Int = Integer.numberOfTrailingZeros(words)

class DitDahAxiLiteSram32Layers(parameter: DitDahAxiLiteSram32Parameter) extends LayerInterface(parameter):
  def layers = if parameter.enableFormalLayers then Seq(DitDahSocLayerSchema.formalLayer) else Seq.empty

class DitDahAxiLiteSram32Probe(parameter: DitDahAxiLiteSram32Parameter)
    extends DVBundle[DitDahAxiLiteSram32Parameter, DitDahAxiLiteSram32Layers](parameter)

class DitDahAxiLiteSram32IO(parameter: DitDahAxiLiteSram32Parameter) extends HWBundle(parameter):
  val clock = Flipped(new ClockBundle)
  val reset = Flipped(new ResetBundle)
  val axi   = Flipped(new Axi4LiteBundle(32, 32))

@generator
object DitDahAxiLiteSram32
    extends Generator[
      DitDahAxiLiteSram32Parameter,
      DitDahAxiLiteSram32Layers,
      DitDahAxiLiteSram32IO,
      DitDahAxiLiteSram32Probe
    ]:
  override def moduleName(parameter: DitDahAxiLiteSram32Parameter): String = "DitDahAxiLiteSram32"

  def architecture(parameter: DitDahAxiLiteSram32Parameter) =
    val io = summon[Interface[DitDahAxiLiteSram32IO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val idxW = parameter.idxBits
    val respOkay = 0.U(2)
    val respSlverr = 2.U(2)

    val awHeld = RegInit(false.B)
    val awAddrReg = RegInit(0.U(32))
    val wHeld = RegInit(false.B)
    val wDataReg = RegInit(0.U(32))
    val wStrbReg = RegInit(0.U(4))

    val bValid = RegInit(false.B)
    val bResp = RegInit(respOkay)
    val rValid = RegInit(false.B)
    val rFresh = RegInit(false.B)
    val rOk = RegInit(false.B)
    val rDataHold = RegInit(0.U(32))
    val rResp = RegInit(respOkay)

    val awReady = !awHeld & !bValid
    val wReady = !wHeld & !bValid
    val awFire = io.axi.aw.valid & awReady
    val wFire = io.axi.w.valid & wReady
    val wrCommit = !bValid & (awHeld | awFire) & (wHeld | wFire)
    val wrAddr = awHeld.?(awAddrReg, io.axi.aw.bits.addr)
    val wrData = wHeld.?(wDataReg, io.axi.w.bits.data)
    val wrStrb = wHeld.?(wStrbReg, io.axi.w.bits.strb)
    val wrOk = wrAddr < parameter.memBytes.U(32)
    val wrIdx = wrAddr.asBits.bits(idxW + 1, 2).asUInt

    val arReady = !rValid
    val arFire = io.axi.ar.valid & arReady
    val rdOk = io.axi.ar.bits.addr < parameter.memBytes.U(32)
    val rdIdx = io.axi.ar.bits.addr.asBits.bits(idxW + 1, 2).asUInt

    val memRdata = Wire(UInt(32))
    if parameter.useVerilogMem then
      val memInst = DitDahByteSram32.instantiate(DitDahByteSram32Parameter(parameter.words, parameter.initHex))
      memInst.io.clock := io.clock.clock
      memInst.io.wrEn := wrCommit & wrOk
      memInst.io.wrIdx := wrIdx
      memInst.io.wrData := wrData
      memInst.io.wrStrb := wrStrb
      memInst.io.rdEn := arFire & rdOk
      memInst.io.rdIdx := rdIdx
      memRdata := memInst.io.rdData
    else
      val lanes = (0 until 4).map { b =>
        StorageArray(
          s"sram32_lane$b",
          parameter.words,
          8,
          rdIdx,
          wrIdx,
          wrData.asBits.bits(8 * b + 7, 8 * b).asUInt,
          wrCommit & wrOk & wrStrb.asBits.bit(b),
          arFire & rdOk,
          io.clock.clock
        )
      }
      memRdata := (lanes(3).asBits ## lanes(2).asBits ## lanes(1).asBits ## lanes(0).asBits).asUInt

    when(awFire & !wrCommit) {
      awHeld := true.B
      awAddrReg := io.axi.aw.bits.addr
    }.otherwise {
      when(wrCommit) { awHeld := false.B }
    }

    when(wFire & !wrCommit) {
      wHeld := true.B
      wDataReg := io.axi.w.bits.data
      wStrbReg := io.axi.w.bits.strb
    }.otherwise {
      when(wrCommit) { wHeld := false.B }
    }

    when(bValid & io.axi.b.ready) { bValid := false.B }
    when(wrCommit) {
      bValid := true.B
      bResp := wrOk.?(respOkay, respSlverr)
    }

    val liveRdata = rOk.?(rFresh.?(memRdata, rDataHold), 0.U(32))
    when(rFresh & !io.axi.r.ready) { rDataHold := memRdata }
    rFresh := false.B
    when(rValid & io.axi.r.ready) { rValid := false.B }
    when(arFire) {
      rValid := true.B
      rFresh := true.B
      rOk := rdOk
      rResp := rdOk.?(respOkay, respSlverr)
    }

    io.axi.aw.ready := awReady
    io.axi.w.ready := wReady
    io.axi.b.valid := bValid
    io.axi.b.bits.resp := bResp
    io.axi.ar.ready := arReady
    io.axi.r.valid := rValid
    io.axi.r.bits.data := liveRdata
    io.axi.r.bits.resp := rResp

    DitDahSocFormal.safety(parameter.enableFormalLayers):
      DitDahSocFormal.assertActive(!(io.axi.b.valid & io.axi.aw.ready), "sram32_b_excludes_aw")
      DitDahSocFormal.assertActive(!(io.axi.b.valid & io.axi.w.ready), "sram32_b_excludes_w")
      DitDahSocFormal.assertActive(!(io.axi.r.valid & io.axi.ar.ready), "sram32_r_excludes_ar")
      DitDahSocFormal.assertDecoupledStable(
        io.axi.b.valid, io.axi.b.ready, io.axi.b.bits.resp.asBits, 2, "sram32_b_stable"
      )
      DitDahSocFormal.assertDecoupledStable(
        io.axi.r.valid, io.axi.r.ready, io.axi.r.bits.data.asBits ## io.axi.r.bits.resp.asBits, 34, "sram32_r_stable"
      )

    DitDahSocFormal.cover(parameter.enableFormalLayers):
      DitDahSocFormal.coverActive(wrCommit & wrOk, "sram32_cover_wr_ok")
      DitDahSocFormal.coverActive(wrCommit & !wrOk, "sram32_cover_wr_oob")
      DitDahSocFormal.coverActive(arFire & rdOk, "sram32_cover_rd_ok")
      DitDahSocFormal.coverActive(arFire & !rdOk, "sram32_cover_rd_oob")

// ---------------------------------------------------------------------------
// 4. DitDahBootRom: 64-bit AXI4 read-only BootROM (0x0001_0000)
// ---------------------------------------------------------------------------

case class DitDahRomArray64Parameter(
  romLines: Int = 8192,
  dataBits: Int = 64,
  romInitFile: String = ""
) extends Parameter derives ReadWriter:
  require(romLines >= 4 && (romLines & (romLines - 1)) == 0, s"romLines must be power of two >= 4, got $romLines")
  require(dataBits == 64, s"DitDahRomArray64 requires 64-bit data, got $dataBits")
  def idxBits: Int = Integer.numberOfTrailingZeros(romLines)

class DitDahRomArray64Layers(parameter: DitDahRomArray64Parameter) extends LayerInterface(parameter):
  def layers = Seq.empty

class DitDahRomArray64Probe(parameter: DitDahRomArray64Parameter)
    extends DVBundle[DitDahRomArray64Parameter, DitDahRomArray64Layers](parameter)

class DitDahRomArray64IO(parameter: DitDahRomArray64Parameter) extends HWBundle(parameter):
  val clock  = Flipped(Clock())
  val rdEn   = Flipped(Bool())
  val rdIdx  = Flipped(UInt(parameter.idxBits))
  val rdData = Aligned(UInt(parameter.dataBits))

case class DitDahRomArray64VerilogParameter(
  ROM_LINES: Int,
  IDX_WIDTH: Int,
  DATA_WIDTH: Int,
  ROM_INIT_FILE: String
) extends VerilogParameter

@generator
object DitDahRomArray64
    extends VerilogWrapper[
      DitDahRomArray64Parameter,
      DitDahRomArray64Layers,
      DitDahRomArray64IO,
      DitDahRomArray64Probe,
      DitDahRomArray64VerilogParameter
    ]:
  def verilogModuleName(parameter: DitDahRomArray64Parameter): String = "DitDahRomArray64"
  def verilogParameter(parameter: DitDahRomArray64Parameter): DitDahRomArray64VerilogParameter =
    DitDahRomArray64VerilogParameter(parameter.romLines, parameter.idxBits, parameter.dataBits, parameter.romInitFile)

case class DitDahBootRomParameter(
  addressBits: Int = 56,
  dataBits: Int = 64,
  idBits: Int = 4,
  baseAddress: Long = 0x00010000L,
  romBytes: Int = 65536,
  romInitFile: String = "",
  useVerilogRom: Boolean = true,
  enableFormalLayers: Boolean = false
) extends Parameter derives ReadWriter:
  require(addressBits >= 32 && addressBits <= 56, s"addressBits $addressBits out of [32, 56]")
  require(dataBits == 64, s"DitDahBootRom requires 64-bit data, got $dataBits")
  require(idBits >= 1, s"idBits must be positive, got $idBits")
  val romLines: Int = romBytes / (dataBits / 8)
  require(romBytes >= 32 && (romBytes % 8) == 0 && (romLines & (romLines - 1)) == 0,
    s"romBytes ($romBytes) must yield a power-of-two line count >= 4")
  val idxBits: Int = Integer.numberOfTrailingZeros(romLines)

  def axiParameter: AxiParameter = AxiParameter(addressBits, dataBits, idBits)

class DitDahBootRomLayers(parameter: DitDahBootRomParameter) extends LayerInterface(parameter):
  def layers = if parameter.enableFormalLayers then Seq(DitDahSocLayerSchema.formalLayer) else Seq.empty

class DitDahBootRomProbe(parameter: DitDahBootRomParameter)
    extends DVBundle[DitDahBootRomParameter, DitDahBootRomLayers](parameter)

class DitDahBootRomIO(parameter: DitDahBootRomParameter) extends HWBundle(parameter):
  val clock = Flipped(new ClockBundle)
  val reset = Flipped(new ResetBundle)
  val axi   = Flipped(new AxiBundle(parameter.axiParameter))

@generator
object DitDahBootRom
    extends Generator[
      DitDahBootRomParameter,
      DitDahBootRomLayers,
      DitDahBootRomIO,
      DitDahBootRomProbe
    ]:
  override def moduleName(parameter: DitDahBootRomParameter): String = "DitDahBootRom"

  def architecture(parameter: DitDahBootRomParameter) =
    val io = summon[Interface[DitDahBootRomIO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val addrW = parameter.addressBits
    val idW = parameter.idBits
    val idxW = parameter.idxBits
    val respOkay = 0.U(2)
    val respSlverr = 2.U(2)
    val baseU = BigInt(parameter.baseAddress).U(addrW)
    val endU = BigInt(parameter.baseAddress + parameter.romBytes.toLong - 1L).U(addrW)

    def addW(a: Referable[UInt], b: Referable[UInt], w: Int)(using Block): Referable[UInt] =
      (a + b).asBits.bits(w - 1, 0).asUInt
    def subW(a: Referable[UInt], b: Referable[UInt], w: Int)(using Block): Referable[UInt] =
      (a - b).asBits.bits(w - 1, 0).asUInt

    // Read-only write path: drain write bursts and always return SLVERR
    val awCaptured = RegInit(false.B)
    val wCaptured = RegInit(false.B)
    val bValid = RegInit(false.B)
    val awIdReg = RegInit(0.U(idW))
    val bIdReg = RegInit(0.U(idW))

    io.axi.aw.ready := !awCaptured & !bValid
    io.axi.w.ready := !wCaptured & !bValid
    io.axi.b.valid := bValid
    io.axi.b.bits.id := bIdReg
    io.axi.b.bits.resp := respSlverr

    val awFire = io.axi.aw.valid & io.axi.aw.ready
    val wFire = io.axi.w.valid & io.axi.w.ready
    val wrDone = (awCaptured | awFire) & (wCaptured | (wFire & io.axi.w.bits.last)) & !bValid

    when(bValid & io.axi.b.ready) { bValid := false.B }
    when(wrDone) {
      awCaptured := false.B
      wCaptured := false.B
      bValid := true.B
      bIdReg := awCaptured.?(awIdReg, io.axi.aw.bits.id)
    }.otherwise {
      when(awFire) {
        awCaptured := true.B
        awIdReg := io.axi.aw.bits.id
      }
      when(wFire & io.axi.w.bits.last) { wCaptured := true.B }
    }

    // Read path FSM: 0=R_IDLE, 1=R_FETCH, 2=R_DATA
    val rState = RegInit(0.U(2))
    val rIdReg = RegInit(0.U(idW))
    val rAddrReg = RegInit(0.U(addrW))
    val rSizeReg = RegInit(3.U(3))
    val rBeatsLeft = RegInit(0.U(8))
    val rIncr = RegInit(true.B)
    val rDataReg = RegInit(0.U(64))
    val rRespReg = RegInit(respOkay)

    val arFire = io.axi.ar.valid & (rState === 0.U(2))
    val curInRange = (rAddrReg >= baseU) & (rAddrReg <= endU)
    val curOffset = subW(rAddrReg, baseU, addrW)
    val curIdx = curOffset.asBits.bits(idxW + 2, 3).asUInt

    val beatStep = Wire(UInt(addrW))
    beatStep := 8.U(addrW)
    when(rSizeReg === 0.U(3)) { beatStep := 1.U(addrW) }
    when(rSizeReg === 1.U(3)) { beatStep := 2.U(addrW) }
    when(rSizeReg === 2.U(3)) { beatStep := 4.U(addrW) }

    val romRdata = Wire(UInt(64))
    if parameter.useVerilogRom then
      val romInst = DitDahRomArray64.instantiate(
        DitDahRomArray64Parameter(parameter.romLines, parameter.dataBits, parameter.romInitFile)
      )
      romInst.io.clock := io.clock.clock
      romInst.io.rdEn := (rState === 1.U(2)) & curInRange
      romInst.io.rdIdx := curIdx
      romRdata := romInst.io.rdData
    else
      // Minimal jump-to-0x8000_0000 trampoline when elaborated standalone without ROM_INIT_FILE
      val inlineReg = RegInit(0.U(64))
      when(rState === 1.U(2)) {
        val word = Wire(UInt(64))
        word := 0.U(64)
        when(curIdx === 0.U(idxW)) { word := BigInt("00000597f1402573", 16).U(64) }
        when(curIdx === 1.U(idxW)) { word := BigInt("0010029303c58593", 16).U(64) }
        when(curIdx === 2.U(idxW)) { word := BigInt("0002806701f29293", 16).U(64) }
        when(curIdx === 3.U(idxW)) { word := BigInt("0000001300000013", 16).U(64) }
        inlineReg := word
      }
      romRdata := inlineReg

    val rFetchDone = RegInit(false.B)
    rFetchDone := false.B

    when(rState === 0.U(2)) {
      when(arFire) {
        rIdReg := io.axi.ar.bits.id
        rAddrReg := io.axi.ar.bits.addr
        rSizeReg := io.axi.ar.bits.size
        rBeatsLeft := io.axi.ar.bits.len
        rIncr := io.axi.ar.bits.burst === 1.U(2)
        rState := 1.U(2)
      }
    }.otherwise {
      when(rState === 1.U(2)) {
        rFetchDone := true.B
        rRespReg := curInRange.?(respOkay, respSlverr)
        rState := 2.U(2)
      }.otherwise {
        when(rFetchDone) { rDataReg := (rRespReg === respOkay).?(romRdata, 0.U(64)) }
        when(io.axi.r.ready) {
          when(rBeatsLeft === 0.U(8)) {
            rState := 0.U(2)
          }.otherwise {
            rBeatsLeft := subW(rBeatsLeft, 1.U(8), 8)
            when(rIncr) { rAddrReg := addW(rAddrReg, beatStep, addrW) }
            rState := 1.U(2)
          }
        }
      }
    }

    val liveRdata = rFetchDone.?((rRespReg === respOkay).?(romRdata, 0.U(64)), rDataReg)
    io.axi.ar.ready := rState === 0.U(2)
    io.axi.r.valid := rState === 2.U(2)
    io.axi.r.bits.id := rIdReg
    io.axi.r.bits.data := liveRdata
    io.axi.r.bits.resp := rRespReg
    io.axi.r.bits.last := rBeatsLeft === 0.U(8)

    DitDahSocFormal.safety(parameter.enableFormalLayers):
      DitDahSocFormal.assertActive(!io.axi.b.valid | (io.axi.b.bits.resp === respSlverr), "bootrom_write_always_slverr")
      DitDahSocFormal.assertActive(!(io.axi.b.valid & io.axi.aw.ready), "bootrom_b_excludes_aw")
      DitDahSocFormal.assertActive(!(io.axi.r.valid & io.axi.ar.ready), "bootrom_r_excludes_ar")
      DitDahSocFormal.assertDecoupledStable(
        io.axi.b.valid, io.axi.b.ready, io.axi.b.bits.id.asBits ## io.axi.b.bits.resp.asBits, idW + 2, "bootrom_b_stable"
      )
      DitDahSocFormal.assertDecoupledStable(
        io.axi.r.valid, io.axi.r.ready,
        io.axi.r.bits.id.asBits ## io.axi.r.bits.data.asBits ## io.axi.r.bits.resp.asBits ## io.axi.r.bits.last.asBits,
        idW + 67, "bootrom_r_stable"
      )

    DitDahSocFormal.cover(parameter.enableFormalLayers):
      DitDahSocFormal.coverActive(arFire & (io.axi.ar.bits.len === 0.U(8)), "bootrom_cover_single_rd")
      DitDahSocFormal.coverActive(arFire & (io.axi.ar.bits.len =/= 0.U(8)), "bootrom_cover_burst_rd")
      DitDahSocFormal.coverActive(io.axi.b.valid, "bootrom_cover_wr_slverr")
