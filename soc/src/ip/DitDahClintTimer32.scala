// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc.ip

import com.vowstar.ditdah.protocol.{Axi4LiteBundle, ClockBundle, IrqLinesBundle, PulseBundle, ResetBundle, TimeValueBundle}
import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{*, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*
import org.llvm.mlir.scalalib.capi.ir.Block
import upickle.default.ReadWriter

case class DitDahClintTimer32Parameter(
  baseAddress: Long = 0x02000000L,
  addressBits: Int = 32,
  dataBits: Int = 32,
  enableFormalLayers: Boolean = false
) extends Parameter derives ReadWriter:
  require(addressBits == 32, s"DitDahClintTimer32 requires 32-bit address, got $addressBits")
  require(dataBits == 32, s"DitDahClintTimer32 requires 32-bit data, got $dataBits")
  require((baseAddress & 0xffffL) == 0L, f"CLINT baseAddress 0x$baseAddress%x must be 64 KiB aligned")

class DitDahClintTimer32Layers(parameter: DitDahClintTimer32Parameter) extends LayerInterface(parameter):
  def layers = if parameter.enableFormalLayers then Seq(DitDahSocLayerSchema.formalLayer) else Seq.empty

class DitDahClintTimer32Probe(parameter: DitDahClintTimer32Parameter)
    extends DVBundle[DitDahClintTimer32Parameter, DitDahClintTimer32Layers](parameter)

class DitDahClintTimer32IO(parameter: DitDahClintTimer32Parameter) extends HWBundle(parameter):
  val clock    = Flipped(new ClockBundle)
  val reset    = Flipped(new ResetBundle)
  val timeTick = Flipped(new PulseBundle)
  val axi      = Flipped(new Axi4LiteBundle(parameter.addressBits, parameter.dataBits))
  val msip      = Aligned(new IrqLinesBundle(1))
  val mtip      = Aligned(new IrqLinesBundle(1))
  val timeValue = Aligned(new TimeValueBundle)

@generator
object DitDahClintTimer32
    extends Generator[
      DitDahClintTimer32Parameter,
      DitDahClintTimer32Layers,
      DitDahClintTimer32IO,
      DitDahClintTimer32Probe
    ]:
  override def moduleName(parameter: DitDahClintTimer32Parameter): String = "DitDahClintTimer32"

  def architecture(parameter: DitDahClintTimer32Parameter) =
    val io = summon[Interface[DitDahClintTimer32IO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val baseHi = ((parameter.baseAddress >>> 16) & 0xffffL).U(16)
    val respOkay = 0.U(2)
    val respSlverr = 2.U(2)

    def applyStrb(oldVal: Referable[UInt], newVal: Referable[UInt], strb: Referable[UInt])(using Block): Referable[UInt] =
      val b0 = strb.asBits.bit(0).?(newVal.asBits.bits(7, 0), oldVal.asBits.bits(7, 0))
      val b1 = strb.asBits.bit(1).?(newVal.asBits.bits(15, 8), oldVal.asBits.bits(15, 8))
      val b2 = strb.asBits.bit(2).?(newVal.asBits.bits(23, 16), oldVal.asBits.bits(23, 16))
      val b3 = strb.asBits.bit(3).?(newVal.asBits.bits(31, 24), oldVal.asBits.bits(31, 24))
      (b3 ## b2 ## b1 ## b0).asUInt

    def isValidAddr(addr: Referable[UInt])(using Block): Referable[Bool] =
      val hiOk = addr.asBits.bits(31, 16).asUInt === baseHi
      val off = addr.asBits.bits(15, 0).asUInt
      val offOk = (off === 0x0000.U(16)) | (off === 0x4000.U(16)) | (off === 0x4004.U(16)) |
        (off === 0xbff8.U(16)) | (off === 0xbffc.U(16))
      hiOk & offOk

    val msipReg = RegInit(false.B)
    val mtimeLo = RegInit(0.U(32))
    val mtimeHi = RegInit(0.U(32))
    val mtimecmpLo = RegInit(BigInt("ffffffff", 16).U(32))
    val mtimecmpHi = RegInit(BigInt("ffffffff", 16).U(32))

    val mtime = (mtimeHi.asBits ## mtimeLo.asBits).asUInt
    val mtimecmp = (mtimecmpHi.asBits ## mtimecmpLo.asBits).asUInt

    val awHeld = RegInit(false.B)
    val awAddrReg = RegInit(0.U(32))
    val wHeld = RegInit(false.B)
    val wDataReg = RegInit(0.U(32))
    val wStrbReg = RegInit(0.U(4))

    val bValid = RegInit(false.B)
    val bResp = RegInit(respOkay)
    val rValid = RegInit(false.B)
    val rData = RegInit(0.U(32))
    val rResp = RegInit(respOkay)

    val awReady = !awHeld & !bValid
    val wReady = !wHeld & !bValid
    val awFire = io.axi.aw.valid & awReady
    val wFire = io.axi.w.valid & wReady
    val wrCommit = !bValid & (awHeld | awFire) & (wHeld | wFire)
    val wrAddr = awHeld.?(awAddrReg, io.axi.aw.bits.addr)
    val wrData = wHeld.?(wDataReg, io.axi.w.bits.data)
    val wrStrb = wHeld.?(wStrbReg, io.axi.w.bits.strb)
    val wrValid = isValidAddr(wrAddr)
    val wrOff = wrAddr.asBits.bits(15, 0).asUInt

    val arReady = !rValid
    val arFire = io.axi.ar.valid & arReady
    val rdValid = isValidAddr(io.axi.ar.bits.addr)
    val rdOff = io.axi.ar.bits.addr.asBits.bits(15, 0).asUInt

    io.axi.aw.ready := awReady
    io.axi.w.ready := wReady
    io.axi.b.valid := bValid
    io.axi.b.bits.resp := bResp
    io.axi.ar.ready := arReady
    io.axi.r.valid := rValid
    io.axi.r.bits.data := rData
    io.axi.r.bits.resp := rResp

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
      bResp := wrValid.?(respOkay, respSlverr)
    }

    val wrMtimeLo = wrCommit & wrValid & (wrOff === 0xbff8.U(16))
    val wrMtimeHi = wrCommit & wrValid & (wrOff === 0xbffc.U(16))
    val mtimeNext = (mtime + 1.U(64)).asBits.bits(63, 0).asUInt

    when(wrMtimeLo) {
      mtimeLo := applyStrb(mtimeLo, wrData, wrStrb)
    }.otherwise {
      when(wrMtimeHi) {
        mtimeHi := applyStrb(mtimeHi, wrData, wrStrb)
      }.otherwise {
        when(io.timeTick.tick) {
          mtimeLo := mtimeNext.asBits.bits(31, 0).asUInt
          mtimeHi := mtimeNext.asBits.bits(63, 32).asUInt
        }
      }
    }

    when(wrCommit & wrValid) {
      when(wrOff === 0x0000.U(16) & wrStrb.asBits.bit(0)) { msipReg := wrData.asBits.bit(0) }
      when(wrOff === 0x4000.U(16)) { mtimecmpLo := applyStrb(mtimecmpLo, wrData, wrStrb) }
      when(wrOff === 0x4004.U(16)) { mtimecmpHi := applyStrb(mtimecmpHi, wrData, wrStrb) }
    }

    when(rValid & io.axi.r.ready) { rValid := false.B }
    when(arFire) {
      rValid := true.B
      rResp := rdValid.?(respOkay, respSlverr)
      val rdMux = Wire(UInt(32))
      rdMux := 0.U(32)
      when(rdValid) {
        when(rdOff === 0x0000.U(16)) { rdMux := (0.B(31) ## msipReg.asBits).asUInt }
        when(rdOff === 0x4000.U(16)) { rdMux := mtimecmpLo }
        when(rdOff === 0x4004.U(16)) { rdMux := mtimecmpHi }
        when(rdOff === 0xbff8.U(16)) { rdMux := mtimeLo }
        when(rdOff === 0xbffc.U(16)) { rdMux := mtimeHi }
      }
      rData := rdMux
    }

    io.msip.lines      := msipReg.asBits.asUInt
    io.mtip.lines      := (mtime >= mtimecmp).asBits.asUInt
    io.timeValue.value := mtime

    DitDahSocFormal.assume(parameter.enableFormalLayers):
      DitDahSocFormal.assumeDecoupledStable(
        io.axi.aw.valid, io.axi.aw.ready,
        io.axi.aw.bits.addr.asBits ## io.axi.aw.bits.prot.asBits, 35,
        "clint_assume_aw_stable"
      )
      DitDahSocFormal.assumeDecoupledStable(
        io.axi.w.valid, io.axi.w.ready,
        io.axi.w.bits.data.asBits ## io.axi.w.bits.strb.asBits, 36,
        "clint_assume_w_stable"
      )
      DitDahSocFormal.assumeDecoupledStable(
        io.axi.ar.valid, io.axi.ar.ready,
        io.axi.ar.bits.addr.asBits ## io.axi.ar.bits.prot.asBits, 35,
        "clint_assume_ar_stable"
      )

    DitDahSocFormal.safety(parameter.enableFormalLayers):
      DitDahSocFormal.assertDecoupledStable(
        io.axi.b.valid, io.axi.b.ready, io.axi.b.bits.resp.asBits, 2, "clint_b_stable"
      )
      DitDahSocFormal.assertDecoupledStable(
        io.axi.r.valid, io.axi.r.ready,
        io.axi.r.bits.data.asBits ## io.axi.r.bits.resp.asBits, 34, "clint_r_stable"
      )
      DitDahSocFormal.assertActive(!(io.axi.b.valid & io.axi.aw.ready), "clint_b_excludes_aw_ready")
      DitDahSocFormal.assertActive(!(io.axi.b.valid & io.axi.w.ready), "clint_b_excludes_w_ready")
      DitDahSocFormal.assertActive(!(io.axi.r.valid & io.axi.ar.ready), "clint_r_excludes_ar_ready")
      DitDahSocFormal.assertActive(io.mtip.lines.asBits.bit(0) === (mtime >= mtimecmp), "clint_mtip_eq_cmp")
      DitDahSocFormal.assertActive(io.timeValue.value === mtime, "clint_time_value_eq_mtime")

      val prevValid = RegInit(false.B)
      val prevMtime = RegInit(0.U(64))
      val prevTick = RegInit(false.B)
      val prevWrMtime = RegInit(false.B)
      prevValid := true.B
      prevMtime := mtime
      prevTick := io.timeTick.tick
      prevWrMtime := wrMtimeLo | wrMtimeHi
      val expectedTickMtime = (prevMtime + 1.U(64)).asBits.bits(63, 0).asUInt
      DitDahSocFormal.assertActive(
        !(prevValid & !prevWrMtime & prevTick) | (mtime === expectedTickMtime),
        "clint_mtime_increments_on_tick"
      )
      DitDahSocFormal.assertActive(
        !(prevValid & !prevWrMtime & !prevTick) | (mtime === prevMtime),
        "clint_mtime_holds_without_tick"
      )

    DitDahSocFormal.cover(parameter.enableFormalLayers):
      DitDahSocFormal.coverActive(wrCommit & wrValid, "clint_cover_valid_write")
      DitDahSocFormal.coverActive(arFire & rdValid, "clint_cover_valid_read")
      DitDahSocFormal.coverActive(io.axi.r.valid & (io.axi.r.bits.resp === respSlverr), "clint_cover_read_slverr")
      DitDahSocFormal.coverActive(io.mtip.lines.asBits.bit(0), "clint_cover_mtip_high")
      DitDahSocFormal.coverActive(io.msip.lines.asBits.bit(0), "clint_cover_msip_high")
