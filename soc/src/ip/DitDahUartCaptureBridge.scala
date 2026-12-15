// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc.ip

import com.vowstar.ditdah.a1.{AxiBundle, AxiParameter}
import com.vowstar.ditdah.protocol.{ClockBundle, ResetBundle}
import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{*, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*
import org.llvm.mlir.scalalib.capi.ir.Block
import upickle.default.ReadWriter

class SerialRxBundle extends Bundle:
  val rx: BundleField[Bool] = Aligned(Bool())

class UartTapByteBundle extends Bundle:
  val valid: BundleField[Bool] = Aligned(Bool())
  val data:  BundleField[UInt] = Aligned(UInt(8))

case class DitDahUartRxTapParameter(
  clockHz: Long = 40000000L,
  baudRate: Int = 115200,
  enableFormalLayers: Boolean = false
) extends Parameter derives ReadWriter:
  require(clockHz > 0L && baudRate > 0, "clockHz and baudRate must be positive")
  val bitTicks: Int = ((clockHz + baudRate.toLong / 2L) / baudRate.toLong).toInt
  require(bitTicks >= 2, s"clockHz ($clockHz) must be at least 2x baudRate ($baudRate)")
  val halfBit: Int = math.max(1, bitTicks / 2)
  val cntBits: Int = math.max(1, 32 - Integer.numberOfLeadingZeros(bitTicks))

class DitDahUartRxTapLayers(parameter: DitDahUartRxTapParameter) extends LayerInterface(parameter):
  def layers = if parameter.enableFormalLayers then Seq(DitDahSocLayerSchema.formalLayer) else Seq.empty

class DitDahUartRxTapProbe(parameter: DitDahUartRxTapParameter)
    extends DVBundle[DitDahUartRxTapParameter, DitDahUartRxTapLayers](parameter)

class DitDahUartRxTapIO(parameter: DitDahUartRxTapParameter) extends HWBundle(parameter):
  val clock  = Flipped(new ClockBundle)
  val reset  = Flipped(new ResetBundle)
  val serial = Flipped(new SerialRxBundle)
  val out    = Aligned(new UartTapByteBundle)

@generator
object DitDahUartRxTap
    extends Generator[
      DitDahUartRxTapParameter,
      DitDahUartRxTapLayers,
      DitDahUartRxTapIO,
      DitDahUartRxTapProbe
    ]:
  override def moduleName(parameter: DitDahUartRxTapParameter): String = "DitDahUartRxTap"

  def architecture(parameter: DitDahUartRxTapParameter) =
    val io = summon[Interface[DitDahUartRxTapIO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val cntW = parameter.cntBits
    val fullReload = (parameter.bitTicks - 1).U(cntW)
    val halfReload = (parameter.halfBit - 1).U(cntW)

    // States: 0=IDLE, 1=START, 2=DATA, 3=STOP
    val s1 = RegInit(true.B)
    val s2 = RegInit(true.B)
    val state = RegInit(0.U(2))
    val cnt = RegInit(0.U(cntW))
    val bitIdx = RegInit(0.U(3))
    val shiftBits = Seq.fill(8)(RegInit(false.B))
    val byteValid = RegInit(false.B)
    val byteData = RegInit(0.U(8))

    s1 := io.serial.rx
    s2 := s1
    byteValid := false.B

    val shiftWord = shiftBits.reverse.map(_.asBits).reduce(_ ## _).asUInt

    when(state === 0.U(2)) {
      when(!s2) {
        state := 1.U(2)
        cnt := halfReload
      }
    }.otherwise {
      when(state === 1.U(2)) {
        when(cnt =/= 0.U(cntW)) {
          cnt := (cnt - 1.U(cntW)).asBits.bits(cntW - 1, 0).asUInt
        }.otherwise {
          when(!s2) {
            state := 2.U(2)
            bitIdx := 0.U(3)
            cnt := fullReload
          }.otherwise {
            state := 0.U(2)
          }
        }
      }.otherwise {
        when(state === 2.U(2)) {
          when(cnt =/= 0.U(cntW)) {
            cnt := (cnt - 1.U(cntW)).asBits.bits(cntW - 1, 0).asUInt
          }.otherwise {
            for b <- 0 until 8 do when(bitIdx === b.U(3)) { shiftBits(b) := s2 }
            cnt := fullReload
            when(bitIdx === 7.U(3)) {
              state := 3.U(2)
            }.otherwise {
              bitIdx := (bitIdx + 1.U(3)).asBits.bits(2, 0).asUInt
            }
          }
        }.otherwise {
          when(cnt =/= 0.U(cntW)) {
            cnt := (cnt - 1.U(cntW)).asBits.bits(cntW - 1, 0).asUInt
          }.otherwise {
            when(s2) {
              byteValid := true.B
              byteData := shiftWord
            }
            state := 0.U(2)
          }
        }
      }
    }

    io.out.valid := byteValid
    io.out.data := byteData

    DitDahSocFormal.safety(parameter.enableFormalLayers):
      DitDahSocFormal.assertActive(cnt <= fullReload, "uart_tap_cnt_bounded")
      DitDahSocFormal.assertActive(!byteValid | (state === 0.U(2)), "uart_tap_valid_only_in_idle")
      val prevValid = RegInit(false.B)
      prevValid := byteValid
      DitDahSocFormal.assertActive(!(prevValid & byteValid), "uart_tap_single_cycle_pulse")

    DitDahSocFormal.cover(parameter.enableFormalLayers):
      DitDahSocFormal.coverActive(state === 1.U(2), "uart_tap_cover_start")
      DitDahSocFormal.coverActive(byteValid, "uart_tap_cover_byte_out")

case class DitDahUartBridgeParameter(
  addressBits: Int = 56,
  dataBits: Int = 64,
  idBits: Int = 4,
  baseAddress: Long = 0x10020000L,
  fifoDepth: Int = 64,
  deviceId: Long = 0x44445542L,
  enableFormalLayers: Boolean = false
) extends Parameter derives ReadWriter:
  require(addressBits >= 32 && addressBits <= 56, s"addressBits $addressBits out of [32, 56]")
  require(Set(32, 64, 128, 256).contains(dataBits), s"unsupported dataBits $dataBits")
  require(idBits >= 1, s"idBits must be positive, got $idBits")
  require(fifoDepth >= 2 && (fifoDepth & (fifoDepth - 1)) == 0 && fifoDepth <= 256,
    s"fifoDepth must be a power of two in [2, 256], got $fifoDepth")
  require((baseAddress & 0xfffL) == 0L, f"baseAddress 0x$baseAddress%x must be 4 KiB aligned")

  def axiParameter: AxiParameter = AxiParameter(addressBits, dataBits, idBits)
  def ptrBits: Int = Integer.numberOfTrailingZeros(fifoDepth)
  def cntBits: Int = ptrBits + 1

class DitDahUartBridgeLayers(parameter: DitDahUartBridgeParameter) extends LayerInterface(parameter):
  def layers = if parameter.enableFormalLayers then Seq(DitDahSocLayerSchema.formalLayer) else Seq.empty

class DitDahUartBridgeProbe(parameter: DitDahUartBridgeParameter)
    extends DVBundle[DitDahUartBridgeParameter, DitDahUartBridgeLayers](parameter)

class DitDahUartBridgeIO(parameter: DitDahUartBridgeParameter) extends HWBundle(parameter):
  val clock = Flipped(new ClockBundle)
  val reset = Flipped(new ResetBundle)
  val axi   = Flipped(new AxiBundle(parameter.axiParameter))
  val ch0   = Flipped(new UartTapByteBundle)
  val ch1   = Flipped(new UartTapByteBundle)

@generator
object DitDahUartBridge
    extends Generator[
      DitDahUartBridgeParameter,
      DitDahUartBridgeLayers,
      DitDahUartBridgeIO,
      DitDahUartBridgeProbe
    ]:
  override def moduleName(parameter: DitDahUartBridgeParameter): String = "DitDahUartBridge"

  def architecture(parameter: DitDahUartBridgeParameter) =
    val io = summon[Interface[DitDahUartBridgeIO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val addrW = parameter.addressBits
    val dataW = parameter.dataBits
    val idW = parameter.idBits
    val busBytes = dataW / 8
    val busShift = Integer.numberOfTrailingZeros(busBytes)
    val wordLanes = busBytes / 4
    val depth = parameter.fifoDepth
    val ptrW = parameter.ptrBits
    val cntW = parameter.cntBits
    val respOkay = 0.U(2)
    val respSlverr = 2.U(2)

    def addW(a: Referable[UInt], b: Referable[UInt], w: Int)(using Block): Referable[UInt] =
      (a + b).asBits.bits(w - 1, 0).asUInt
    def subW(a: Referable[UInt], b: Referable[UInt], w: Int)(using Block): Referable[UInt] =
      (a - b).asBits.bits(w - 1, 0).asUInt
    def readFifo(slots: Seq[Referable[UInt]], idx: Referable[UInt])(using Block): Wire[UInt] =
      val out = Wire(UInt(8))
      out := 0.U(8)
      for i <- 0 until depth do when(idx === i.U(ptrW)) { out := slots(i) }
      out
    def padToUInt(v: Referable[UInt], fromW: Int, toW: Int)(using Block): Referable[UInt] =
      if toW == fromW then v
      else if toW > fromW then (0.B(toW - fromW) ## v.asBits).asUInt
      else v.asBits.bits(toW - 1, 0).asUInt
    def satByte(v: Referable[UInt], w: Int)(using Block): Referable[UInt] =
      if w <= 8 then padToUInt(v, w, 8)
      else (v >= 255.U(w)).?(255.U(8), v.asBits.bits(7, 0).asUInt)

    // AXI4 write channel
    val awCaptured = RegInit(false.B)
    val wCaptured = RegInit(false.B)
    val bValid = RegInit(false.B)
    val awAddrReg = RegInit(0.U(addrW))
    val awIdReg = RegInit(0.U(idW))
    val awBurstErr = RegInit(false.B)
    val wDataReg = RegInit(0.U(dataW))
    val wStrbReg = RegInit(0.U(busBytes))
    val bIdReg = RegInit(0.U(idW))
    val bRespErr = RegInit(false.B)

    io.axi.aw.ready := !awCaptured & !bValid
    io.axi.w.ready := !wCaptured & !bValid
    io.axi.b.valid := bValid
    io.axi.b.bits.id := bIdReg
    io.axi.b.bits.resp := bRespErr.?(respSlverr, respOkay)

    val awFire = io.axi.aw.valid & io.axi.aw.ready
    val wFire = io.axi.w.valid & io.axi.w.ready
    val effAwAddr = awCaptured.?(awAddrReg, io.axi.aw.bits.addr)
    val effAwId = awCaptured.?(awIdReg, io.axi.aw.bits.id)
    val effAwBurstErr = awCaptured.?(awBurstErr, io.axi.aw.bits.len =/= 0.U(8))
    val effWData = wCaptured.?(wDataReg, io.axi.w.bits.data)
    val effWStrb = wCaptured.?(wStrbReg, io.axi.w.bits.strb)
    val wrComplete = (awCaptured | awFire) & (wCaptured | (wFire & io.axi.w.bits.last)) & !bValid

    when(io.axi.b.valid & io.axi.b.ready) { bValid := false.B }
    when(wrComplete) {
      awCaptured := false.B
      wCaptured := false.B
      awBurstErr := false.B
      bValid := true.B
      bIdReg := effAwId
      bRespErr := effAwBurstErr
    }.otherwise {
      when(awFire) {
        awCaptured := true.B
        awAddrReg := io.axi.aw.bits.addr
        awIdReg := io.axi.aw.bits.id
        awBurstErr := io.axi.aw.bits.len =/= 0.U(8)
      }
      when(wFire) {
        wDataReg := io.axi.w.bits.data
        wStrbReg := io.axi.w.bits.strb
        when(io.axi.w.bits.last) { wCaptured := true.B }
      }
    }

    // AXI4 read channel
    val rValid = RegInit(false.B)
    val rDataReg = RegInit(0.U(dataW))
    val rIdReg = RegInit(0.U(idW))
    val rBeatsLeft = RegInit(0.U(8))
    val rRespErr = RegInit(false.B)

    io.axi.ar.ready := !rValid
    io.axi.r.valid := rValid
    io.axi.r.bits.data := rDataReg
    io.axi.r.bits.id := rIdReg
    io.axi.r.bits.resp := rRespErr.?(respSlverr, respOkay)
    io.axi.r.bits.last := rBeatsLeft === 0.U(8)

    val doRead = io.axi.ar.valid & io.axi.ar.ready
    val arBurstErr = io.axi.ar.bits.len =/= 0.U(8)

    // Lane selection and register decode (4 KiB window)
    val wrOff = effAwAddr.asBits.bits(11, 0).asUInt
    val rdOff = io.axi.ar.bits.addr.asBits.bits(11, 0).asUInt
    val wrWordIdx = if wordLanes > 1 then effAwAddr.asBits.bits(busShift - 1, 2).asUInt else 0.U(1)
    val rdWordIdx = if wordLanes > 1 then io.axi.ar.bits.addr.asBits.bits(busShift - 1, 2).asUInt else 0.U(1)

    val wrWord = Wire(UInt(32))
    val wrByte0Strb = Wire(Bool())
    wrWord := effWData.asBits.bits(31, 0).asUInt
    wrByte0Strb := effWStrb.asBits.bit(0)
    if wordLanes > 1 then
      val laneBits = busShift - 2
      for l <- 0 until wordLanes do
        when(wrWordIdx === l.U(laneBits)) {
          wrWord := effWData.asBits.bits(32 * l + 31, 32 * l).asUInt
          wrByte0Strb := effWStrb.asBits.bit(4 * l)
        }

    val wrRegEn = wrComplete & !effAwBurstErr & (wrOff.asBits.bits(1, 0) === 0.B(2)) & wrByte0Strb
    val rdRegEn = doRead & !arBurstErr & (rdOff.asBits.bits(1, 0) === 0.B(2))

    // Dual-channel capture FIFOs
    val ch0Mem = Seq.fill(depth)(RegInit(0.U(8)))
    val ch0Head = RegInit(0.U(ptrW))
    val ch0Tail = RegInit(0.U(ptrW))
    val ch0Cnt = RegInit(0.U(cntW))
    val ch0Ovf = RegInit(false.B)
    val ch0OvfCnt = RegInit(0.U(32))

    val ch1Mem = Seq.fill(depth)(RegInit(0.U(8)))
    val ch1Head = RegInit(0.U(ptrW))
    val ch1Tail = RegInit(0.U(ptrW))
    val ch1Cnt = RegInit(0.U(cntW))
    val ch1Ovf = RegInit(false.B)
    val ch1OvfCnt = RegInit(0.U(32))

    // Register map:
    //   0x000 : ID (RO)
    //   0x004 : STATUS (RO, combined)
    //   0x008 : CTRL (WO: [0]=flush ch0, [1]=flush ch1) / CH0_STATUS (RO)
    //   0x010 : CH0_DATA / CH0_POP (RO, pop-on-read)
    //   0x014 : CH0_OVF_CNT (RO)
    //   0x018 : CH1_STATUS (RO)
    //   0x020 : CH1_DATA / CH1_POP (RO, pop-on-read)
    //   0x024 : CH1_OVF_CNT (RO)
    //   0x028 : CTRL alias (WO)
    val isCtrlWr = wrRegEn & ((wrOff === 0x008.U(12)) | (wrOff === 0x028.U(12)))
    val ch0Flush = isCtrlWr & wrWord.asBits.bit(0)
    val ch1Flush = isCtrlWr & wrWord.asBits.bit(1)

    val ch0ReqPop = rdRegEn & (rdOff === 0x010.U(12))
    val ch1ReqPop = rdRegEn & (rdOff === 0x020.U(12))
    val ch0NotEmpty = ch0Cnt =/= 0.U(cntW)
    val ch1NotEmpty = ch1Cnt =/= 0.U(cntW)
    val ch0DoPop = ch0ReqPop & ch0NotEmpty & !ch0Flush
    val ch1DoPop = ch1ReqPop & ch1NotEmpty & !ch1Flush

    val ch0Full = ch0Cnt === depth.U(cntW)
    val ch1Full = ch1Cnt === depth.U(cntW)
    val ch0DoPush = io.ch0.valid & !ch0Flush & (!ch0Full | ch0DoPop)
    val ch1DoPush = io.ch1.valid & !ch1Flush & (!ch1Full | ch1DoPop)
    val ch0Drop = io.ch0.valid & !ch0Flush & ch0Full & !ch0DoPop
    val ch1Drop = io.ch1.valid & !ch1Flush & ch1Full & !ch1DoPop

    val ch0HeadData = readFifo(ch0Mem, ch0Head)
    val ch1HeadData = readFifo(ch1Mem, ch1Head)

    when(ch0Flush) {
      ch0Head := 0.U(ptrW)
      ch0Tail := 0.U(ptrW)
      ch0Cnt := 0.U(cntW)
      ch0Ovf := false.B
      ch0OvfCnt := 0.U(32)
    }.otherwise {
      for i <- 0 until depth do when(ch0DoPush & (ch0Tail === i.U(ptrW))) { ch0Mem(i) := io.ch0.data }
      when(ch0DoPush) { ch0Tail := addW(ch0Tail, 1.U(ptrW), ptrW) }
      when(ch0DoPop) { ch0Head := addW(ch0Head, 1.U(ptrW), ptrW) }
      when(ch0DoPush & !ch0DoPop) { ch0Cnt := addW(ch0Cnt, 1.U(cntW), cntW) }
      when(!ch0DoPush & ch0DoPop) { ch0Cnt := subW(ch0Cnt, 1.U(cntW), cntW) }
      when(ch0Drop) {
        ch0Ovf := true.B
        when(ch0OvfCnt =/= BigInt("ffffffff", 16).U(32)) {
          ch0OvfCnt := addW(ch0OvfCnt, 1.U(32), 32)
        }
      }
    }

    when(ch1Flush) {
      ch1Head := 0.U(ptrW)
      ch1Tail := 0.U(ptrW)
      ch1Cnt := 0.U(cntW)
      ch1Ovf := false.B
      ch1OvfCnt := 0.U(32)
    }.otherwise {
      for i <- 0 until depth do when(ch1DoPush & (ch1Tail === i.U(ptrW))) { ch1Mem(i) := io.ch1.data }
      when(ch1DoPush) { ch1Tail := addW(ch1Tail, 1.U(ptrW), ptrW) }
      when(ch1DoPop) { ch1Head := addW(ch1Head, 1.U(ptrW), ptrW) }
      when(ch1DoPush & !ch1DoPop) { ch1Cnt := addW(ch1Cnt, 1.U(cntW), cntW) }
      when(!ch1DoPush & ch1DoPop) { ch1Cnt := subW(ch1Cnt, 1.U(cntW), cntW) }
      when(ch1Drop) {
        ch1Ovf := true.B
        when(ch1OvfCnt =/= BigInt("ffffffff", 16).U(32)) {
          ch1OvfCnt := addW(ch1OvfCnt, 1.U(32), 32)
        }
      }
    }

    val statusWord = (0.B(6) ## ch1Ovf.asBits ## ch0Ovf.asBits ##
      0.B(6) ## ch1NotEmpty.asBits ## ch0NotEmpty.asBits ##
      satByte(ch1Cnt, cntW).asBits ## satByte(ch0Cnt, cntW).asBits).asUInt
    val ch0StatusWord = (0.B(7) ## ch0Ovf.asBits ## 0.B(7) ## ch0NotEmpty.asBits ## padToUInt(ch0Cnt, cntW, 16).asBits).asUInt
    val ch1StatusWord = (0.B(7) ## ch1Ovf.asBits ## 0.B(7) ## ch1NotEmpty.asBits ## padToUInt(ch1Cnt, cntW, 16).asBits).asUInt

    val rdWord = Wire(UInt(32))
    rdWord := 0.U(32)
    when(rdOff === 0x000.U(12)) { rdWord := BigInt(parameter.deviceId & 0xffffffffL).U(32) }
    when(rdOff === 0x004.U(12)) { rdWord := statusWord }
    when(rdOff === 0x008.U(12)) { rdWord := ch0StatusWord }
    when(rdOff === 0x010.U(12)) { rdWord := ch0DoPop.?((0.B(23) ## 1.B(1) ## ch0HeadData.asBits).asUInt, 0.U(32)) }
    when(rdOff === 0x014.U(12)) { rdWord := ch0OvfCnt }
    when(rdOff === 0x018.U(12)) { rdWord := ch1StatusWord }
    when(rdOff === 0x020.U(12)) { rdWord := ch1DoPop.?((0.B(23) ## 1.B(1) ## ch1HeadData.asBits).asUInt, 0.U(32)) }
    when(rdOff === 0x024.U(12)) { rdWord := ch1OvfCnt }

    val rdDataPlaced = Wire(UInt(dataW))
    rdDataPlaced := 0.U(dataW)
    if wordLanes == 1 then
      rdDataPlaced := rdWord
    else
      val laneBits = busShift - 2
      for l <- 0 until wordLanes do
        when(rdWordIdx === l.U(laneBits)) {
          val hiBits = dataW - 32 * (l + 1)
          val loBits = 32 * l
          val placed = (hiBits > 0, loBits > 0) match
            case (true, true)   => (0.B(hiBits) ## rdWord.asBits ## 0.B(loBits)).asUInt
            case (true, false)  => (0.B(hiBits) ## rdWord.asBits).asUInt
            case (false, true)  => (rdWord.asBits ## 0.B(loBits)).asUInt
            case (false, false) => rdWord
          rdDataPlaced := placed
        }

    when(io.axi.r.valid & io.axi.r.ready) {
      when(rBeatsLeft === 0.U(8)) { rValid := false.B }
        .otherwise { rBeatsLeft := subW(rBeatsLeft, 1.U(8), 8) }
    }
    when(doRead) {
      rValid := true.B
      rDataReg := rdRegEn.?(rdDataPlaced, 0.U(dataW))
      rIdReg := io.axi.ar.bits.id
      rBeatsLeft := io.axi.ar.bits.len
      rRespErr := arBurstErr
    }

    DitDahSocFormal.assume(parameter.enableFormalLayers):
      DitDahSocFormal.assumeDecoupledStable(
        io.axi.aw.valid, io.axi.aw.ready,
        io.axi.aw.bits.id.asBits ## io.axi.aw.bits.addr.asBits ## io.axi.aw.bits.len.asBits,
        idW + addrW + 8, "uart_bridge_assume_aw_stable"
      )
      DitDahSocFormal.assumeDecoupledStable(
        io.axi.w.valid, io.axi.w.ready,
        io.axi.w.bits.data.asBits ## io.axi.w.bits.strb.asBits ## io.axi.w.bits.last.asBits,
        dataW + busBytes + 1, "uart_bridge_assume_w_stable"
      )
      DitDahSocFormal.assumeDecoupledStable(
        io.axi.ar.valid, io.axi.ar.ready,
        io.axi.ar.bits.id.asBits ## io.axi.ar.bits.addr.asBits ## io.axi.ar.bits.len.asBits,
        idW + addrW + 8, "uart_bridge_assume_ar_stable"
      )

    DitDahSocFormal.safety(parameter.enableFormalLayers):
      DitDahSocFormal.assertActive(ch0Cnt <= depth.U(cntW), "uart_bridge_ch0_cnt_bounded")
      DitDahSocFormal.assertActive(ch1Cnt <= depth.U(cntW), "uart_bridge_ch1_cnt_bounded")
      DitDahSocFormal.assertActive(subW(ch0Tail, ch0Head, ptrW) === ch0Cnt.asBits.bits(ptrW - 1, 0).asUInt, "uart_bridge_ch0_ptr_consistent")
      DitDahSocFormal.assertActive(subW(ch1Tail, ch1Head, ptrW) === ch1Cnt.asBits.bits(ptrW - 1, 0).asUInt, "uart_bridge_ch1_ptr_consistent")

      val prevValid = RegInit(false.B)
      val prevCh0Drop = RegInit(false.B)
      val prevCh0Head = RegInit(0.U(ptrW))
      val prevCh0Tail = RegInit(0.U(ptrW))
      val prevCh0Cnt = RegInit(0.U(cntW))
      val prevCh1Drop = RegInit(false.B)
      val prevCh1Head = RegInit(0.U(ptrW))
      val prevCh1Tail = RegInit(0.U(ptrW))
      val prevCh1Cnt = RegInit(0.U(cntW))
      prevValid := true.B
      prevCh0Drop := ch0Drop
      prevCh0Head := ch0Head
      prevCh0Tail := ch0Tail
      prevCh0Cnt := ch0Cnt
      prevCh1Drop := ch1Drop
      prevCh1Head := ch1Head
      prevCh1Tail := ch1Tail
      prevCh1Cnt := ch1Cnt
      DitDahSocFormal.assertActive(
        !(prevValid & prevCh0Drop) | ((ch0Head === prevCh0Head) & (ch0Tail === prevCh0Tail) & (ch0Cnt === prevCh0Cnt) & ch0Ovf),
        "uart_bridge_ch0_no_overflow_corruption"
      )
      DitDahSocFormal.assertActive(
        !(prevValid & prevCh1Drop) | ((ch1Head === prevCh1Head) & (ch1Tail === prevCh1Tail) & (ch1Cnt === prevCh1Cnt) & ch1Ovf),
        "uart_bridge_ch1_no_overflow_corruption"
      )

      DitDahSocFormal.assertActive(!(io.axi.b.valid & io.axi.aw.ready), "uart_bridge_b_excludes_aw")
      DitDahSocFormal.assertActive(!(io.axi.b.valid & io.axi.w.ready), "uart_bridge_b_excludes_w")
      DitDahSocFormal.assertActive(!(io.axi.r.valid & io.axi.ar.ready), "uart_bridge_r_excludes_ar")
      DitDahSocFormal.assertDecoupledStable(
        io.axi.b.valid, io.axi.b.ready,
        io.axi.b.bits.id.asBits ## io.axi.b.bits.resp.asBits, idW + 2, "uart_bridge_b_stable"
      )
      DitDahSocFormal.assertDecoupledStable(
        io.axi.r.valid, io.axi.r.ready,
        io.axi.r.bits.id.asBits ## io.axi.r.bits.data.asBits ## io.axi.r.bits.resp.asBits ## io.axi.r.bits.last.asBits,
        idW + dataW + 3, "uart_bridge_r_stable"
      )

    DitDahSocFormal.cover(parameter.enableFormalLayers):
      DitDahSocFormal.coverActive(ch0DoPush, "uart_bridge_cover_ch0_push")
      DitDahSocFormal.coverActive(ch0DoPop, "uart_bridge_cover_ch0_pop")
      DitDahSocFormal.coverActive(ch0Drop, "uart_bridge_cover_ch0_drop")
      DitDahSocFormal.coverActive(ch1DoPush, "uart_bridge_cover_ch1_push")
      DitDahSocFormal.coverActive(ch1DoPop, "uart_bridge_cover_ch1_pop")
      DitDahSocFormal.coverActive(ch0Flush | ch1Flush, "uart_bridge_cover_flush")
