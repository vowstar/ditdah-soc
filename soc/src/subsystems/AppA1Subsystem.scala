// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc.subsystems

import com.vowstar.ditdah.a1.{
  AxiAddress,
  AxiBundle,
  AxiParameter,
  DitDahA1Module,
  DitDahA1Parameter,
  DitDahA1StressGen,
  DitDahA1StressGenParameter,
  DitDahA1SynthekeFpga,
  DitDahA1SynthekePlic,
  DitDahA1SynthekePlicParameter,
  DitDahA1Uart16550,
  DitDahA1Uart16550Parameter,
  MemoryRegion
}
import com.vowstar.ditdah.protocol.{*, given}
import com.vowstar.ditdah.soc.ip.*
import me.jiuyang.syntheke.*
import me.jiuyang.syntheke.zaozi.zaozi
import me.jiuyang.zaozi.*
import me.jiuyang.zaozi.default.{generator as hwGenerator, *, given}
import me.jiuyang.zaozi.reftpe.*
import me.jiuyang.zaozi.valuetpe.*
import org.llvm.mlir.scalalib.capi.ir.Block
import upickle.default.ReadWriter

// ---------------------------------------------------------------------------
// 1. DitDahA1SocAxiRouter: 1-to-5 AXI4 router (mem, uart0, plic, +stress, +ubridge)
// ---------------------------------------------------------------------------

case class DitDahA1SocAxiRouterParameter(
  addressBits: Int = 34,
  dataBits: Int = 64,
  idBits: Int = 2,
  uartRegion: AddressRange = AddressRange("uart0", BigInt("10000000", 16), BigInt("1000", 16)),
  plicRegion: AddressRange = AddressRange("plic", BigInt("0c000000", 16), BigInt("04000000", 16)),
  stressRegion: Option[AddressRange] = Some(AddressRange("stress_gen", BigInt("10010000", 16), BigInt("1000", 16))),
  ubridgeRegion: Option[AddressRange] = Some(AddressRange("uart_bridge", BigInt("10020000", 16), BigInt("1000", 16))),
  memRegions: Vector[AddressRange] = Vector(
    AddressRange("bootrom", BigInt("00010000", 16), BigInt("00010000", 16)),
    AddressRange("ram", BigInt("80000000", 16), BigInt("00100000", 16))
  ),
  enableFormalLayers: Boolean = false
) extends Parameter derives ReadWriter:
  require(addressBits >= 32 && addressBits <= 56)
  require(Set(64, 128, 256, 512).contains(dataBits))
  require(idBits >= 1)
  private val limit = BigInt(1) << addressBits
  private val allRegions = Vector(uartRegion, plicRegion) ++ stressRegion.toVector ++ ubridgeRegion.toVector ++ memRegions
  for r <- allRegions do
    require(r.size > 0 && r.base >= 0 && r.end <= limit, s"invalid A1 router region $r")
  for i <- allRegions.indices; j <- (i + 1) until allRegions.size do
    require(!allRegions(i).overlaps(allRegions(j)), s"overlapping A1 router regions ${allRegions(i)} and ${allRegions(j)}")
  def axiParameter: AxiParameter = AxiParameter(addressBits, dataBits, idBits)

class DitDahA1SocAxiRouterLayers(p: DitDahA1SocAxiRouterParameter) extends LayerInterface(p):
  def layers = if p.enableFormalLayers then Seq(DitDahSocLayerSchema.formalLayer) else Seq.empty

class DitDahA1SocAxiRouterProbe(p: DitDahA1SocAxiRouterParameter)
    extends DVBundle[DitDahA1SocAxiRouterParameter, DitDahA1SocAxiRouterLayers](p)

class DitDahA1SocAxiRouterIO(p: DitDahA1SocAxiRouterParameter) extends HWBundle(p):
  val clock   = Flipped(new ClockBundle)
  val reset   = Flipped(new ResetBundle)
  val cpu     = Flipped(new AxiBundle(p.axiParameter))
  val mem     = Aligned(new AxiBundle(p.axiParameter))
  val uart    = Aligned(new AxiBundle(p.axiParameter))
  val plic    = Aligned(new AxiBundle(p.axiParameter))
  val stress  = Option.when(p.stressRegion.nonEmpty)(Aligned(new AxiBundle(p.axiParameter)))
  val ubridge = Option.when(p.ubridgeRegion.nonEmpty)(Aligned(new AxiBundle(p.axiParameter)))

@hwGenerator
object DitDahA1SocAxiRouter
    extends Generator[
      DitDahA1SocAxiRouterParameter,
      DitDahA1SocAxiRouterLayers,
      DitDahA1SocAxiRouterIO,
      DitDahA1SocAxiRouterProbe
    ]:
  override def moduleName(p: DitDahA1SocAxiRouterParameter): String = "DitDahA1SocAxiRouter"

  def architecture(p: DitDahA1SocAxiRouterParameter) =
    val io = summon[Interface[DitDahA1SocAxiRouterIO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val addrW = p.addressBits
    val idW = p.idBits
    val dataW = p.dataBits
    val errIdx = 7

    def inRange(addr: Referable[UInt], r: AddressRange)(using Block): Referable[Bool] =
      (addr >= r.base.U(addrW)) & (addr <= (r.end - 1).U(addrW))
    def subW(a: Referable[UInt], b: Referable[UInt], w: Int)(using Block): Referable[UInt] =
      (a - b).asBits.bits(w - 1, 0).asUInt

    val slavePorts: Seq[(Int, Referable[AxiBundle])] =
      Seq((0, io.mem), (1, io.uart), (2, io.plic)) ++
        io.stress.map(s => (3, s)).toSeq ++
        io.ubridge.map(u => (4, u)).toSeq

    def decodeTarget(addr: Referable[UInt])(using Block): Wire[UInt] =
      val t = Wire(UInt(3)); t := errIdx.U(3)
      val hitMem = p.memRegions.foldLeft[Referable[Bool]](false.B)((acc, r) => acc | inRange(addr, r))
      when(hitMem) { t := 0.U(3) }
      when(inRange(addr, p.uartRegion)) { t := 1.U(3) }
      when(inRange(addr, p.plicRegion)) { t := 2.U(3) }
      p.stressRegion.foreach(r => when(inRange(addr, r)) { t := 3.U(3) })
      p.ubridgeRegion.foreach(r => when(inRange(addr, r)) { t := 4.U(3) })
      t

    val wState = RegInit(0.U(2))
    val wTarget = RegInit(errIdx.U(3))
    val wAddr = Reg(new AxiAddress(p.axiParameter))

    val rState = RegInit(0.U(2))
    val rTarget = RegInit(errIdx.U(3))
    val rAddr = Reg(new AxiAddress(p.axiParameter))
    val rErrRem = RegInit(0.U(8))

    io.cpu.aw.ready := wState === 0.U(2)
    for (idx, s) <- slavePorts do
      val sel = wTarget === idx.U(3)
      s.aw.valid := (wState === 1.U(2)) & sel
      s.aw.bits :<= wAddr
      s.w.valid := (wState === 2.U(2)) & sel & io.cpu.w.valid
      s.w.bits :<= io.cpu.w.bits
      s.b.ready := (wState === 3.U(2)) & sel & io.cpu.b.ready

    val selAwReady = Wire(Bool()); selAwReady := true.B
    val selWReady = Wire(Bool()); selWReady := true.B
    val selBValid = Wire(Bool()); selBValid := true.B
    val selBId = Wire(UInt(idW)); selBId := wAddr.id
    val selBResp = Wire(UInt(2)); selBResp := 3.U(2)
    for (idx, s) <- slavePorts do
      when(wTarget === idx.U(3)) {
        selAwReady := s.aw.ready
        selWReady := s.w.ready
        selBValid := s.b.valid
        selBId := s.b.bits.id
        selBResp := s.b.bits.resp
      }

    io.cpu.w.ready := (wState === 2.U(2)) & selWReady
    io.cpu.b.valid := (wState === 3.U(2)) & selBValid
    io.cpu.b.bits.id := selBId
    io.cpu.b.bits.resp := selBResp

    when(wState === 0.U(2)) {
      when(io.cpu.aw.valid) {
        val tgt = decodeTarget(io.cpu.aw.bits.addr)
        wAddr :<= io.cpu.aw.bits
        wTarget := tgt
        wState := (tgt === errIdx.U(3)).?(2.U(2), 1.U(2))
      }
    }.otherwise {
      when(wState === 1.U(2)) {
        when(selAwReady) { wState := 2.U(2) }
      }.otherwise {
        when(wState === 2.U(2)) {
          when(io.cpu.w.valid & io.cpu.w.ready & io.cpu.w.bits.last) { wState := 3.U(2) }
        }.otherwise {
          when(io.cpu.b.valid & io.cpu.b.ready) { wState := 0.U(2) }
        }
      }
    }

    io.cpu.ar.ready := rState === 0.U(2)
    for (idx, s) <- slavePorts do
      val sel = rTarget === idx.U(3)
      s.ar.valid := (rState === 1.U(2)) & sel
      s.ar.bits :<= rAddr
      s.r.ready := (rState === 2.U(2)) & sel & io.cpu.r.ready

    val selArReady = Wire(Bool()); selArReady := true.B
    val selRValid = Wire(Bool()); selRValid := true.B
    val selRId = Wire(UInt(idW)); selRId := rAddr.id
    val selRData = Wire(UInt(dataW)); selRData := 0.U(dataW)
    val selRResp = Wire(UInt(2)); selRResp := 3.U(2)
    val selRLast = Wire(Bool()); selRLast := rErrRem === 0.U(8)
    for (idx, s) <- slavePorts do
      when(rTarget === idx.U(3)) {
        selArReady := s.ar.ready
        selRValid := s.r.valid
        selRId := s.r.bits.id
        selRData := s.r.bits.data
        selRResp := s.r.bits.resp
        selRLast := s.r.bits.last
      }

    io.cpu.r.valid := (rState === 2.U(2)) & selRValid
    io.cpu.r.bits.id := selRId
    io.cpu.r.bits.data := selRData
    io.cpu.r.bits.resp := selRResp
    io.cpu.r.bits.last := selRLast

    when(rState === 0.U(2)) {
      when(io.cpu.ar.valid) {
        val tgt = decodeTarget(io.cpu.ar.bits.addr)
        rAddr :<= io.cpu.ar.bits
        rTarget := tgt
        rErrRem := io.cpu.ar.bits.len
        rState := (tgt === errIdx.U(3)).?(2.U(2), 1.U(2))
      }
    }.otherwise {
      when(rState === 1.U(2)) {
        when(selArReady) { rState := 2.U(2) }
      }.otherwise {
        when(io.cpu.r.valid & io.cpu.r.ready) {
          when(selRLast) {
            rState := 0.U(2)
          }.otherwise {
            when(rTarget === errIdx.U(3)) {
              rErrRem := subW(rErrRem, 1.U(8), 8)
            }
          }
        }
      }
    }

    val axiParam = p.axiParameter
    def packAxiAddress(a: Referable[AxiAddress])(using Block): (Referable[Bits], Int) =
      val base = a.id.asBits ## a.addr.asBits ## a.len.asBits ## a.size.asBits ##
        a.burst.asBits ## a.lock.asBits ## a.cache.asBits ## a.prot.asBits ## a.qos.asBits
      a.region match
        case Some(reg) => (base ## reg.asBits, idW + addrW + 25 + axiParam.regionBits)
        case None      => (base, idW + addrW + 25)

    DitDahSocFormal.assume(p.enableFormalLayers):
      val (cpuAwBits, cpuAwW) = packAxiAddress(io.cpu.aw.bits)
      DitDahSocFormal.assumeDecoupledStable(io.cpu.aw.valid, io.cpu.aw.ready, cpuAwBits, cpuAwW, "a1_router_assume_cpu_aw_stable")
      val cpuWBits = io.cpu.w.bits.data.asBits ## io.cpu.w.bits.strb.asBits ## io.cpu.w.bits.last.asBits
      DitDahSocFormal.assumeDecoupledStable(io.cpu.w.valid, io.cpu.w.ready, cpuWBits, dataW + dataW / 8 + 1, "a1_router_assume_cpu_w_stable")
      val (cpuArBits, cpuArW) = packAxiAddress(io.cpu.ar.bits)
      DitDahSocFormal.assumeDecoupledStable(io.cpu.ar.valid, io.cpu.ar.ready, cpuArBits, cpuArW, "a1_router_assume_cpu_ar_stable")
      for (idx, s) <- slavePorts do
        val bBits = s.b.bits.id.asBits ## s.b.bits.resp.asBits
        DitDahSocFormal.assumeDecoupledStable(s.b.valid, s.b.ready, bBits, idW + 2, s"a1_router_assume_s${idx}_b_stable")
        val rBits = s.r.bits.id.asBits ## s.r.bits.data.asBits ## s.r.bits.resp.asBits ## s.r.bits.last.asBits
        DitDahSocFormal.assumeDecoupledStable(s.r.valid, s.r.ready, rBits, idW + dataW + 3, s"a1_router_assume_s${idx}_r_stable")

    DitDahSocFormal.safety(p.enableFormalLayers):
      for i <- slavePorts.indices; j <- (i + 1) until slavePorts.size do
        DitDahSocFormal.assertActive(!(slavePorts(i)._2.aw.valid & slavePorts(j)._2.aw.valid), s"a1_xbar_aw_onehot_${i}_${j}")
        DitDahSocFormal.assertActive(!(slavePorts(i)._2.w.valid & slavePorts(j)._2.w.valid), s"a1_xbar_w_onehot_${i}_${j}")
        DitDahSocFormal.assertActive(!(slavePorts(i)._2.ar.valid & slavePorts(j)._2.ar.valid), s"a1_xbar_ar_onehot_${i}_${j}")
        DitDahSocFormal.assertActive(!(slavePorts(i)._2.b.ready & slavePorts(j)._2.b.ready), s"a1_xbar_b_ready_onehot_${i}_${j}")
        DitDahSocFormal.assertActive(!(slavePorts(i)._2.r.ready & slavePorts(j)._2.r.ready), s"a1_xbar_r_ready_onehot_${i}_${j}")

      val memAwHit = p.memRegions.foldLeft[Referable[Bool]](false.B)((acc, r) => acc | inRange(io.mem.aw.bits.addr, r))
      val memArHit = p.memRegions.foldLeft[Referable[Bool]](false.B)((acc, r) => acc | inRange(io.mem.ar.bits.addr, r))
      DitDahSocFormal.assertActive(!io.mem.aw.valid | memAwHit, "a1_router_mem_aw_in_range")
      DitDahSocFormal.assertActive(!io.uart.aw.valid | inRange(io.uart.aw.bits.addr, p.uartRegion), "a1_router_uart_aw_in_range")
      DitDahSocFormal.assertActive(!io.plic.aw.valid | inRange(io.plic.aw.bits.addr, p.plicRegion), "a1_router_plic_aw_in_range")
      DitDahSocFormal.assertActive(!io.mem.ar.valid | memArHit, "a1_router_mem_ar_in_range")
      DitDahSocFormal.assertActive(!io.uart.ar.valid | inRange(io.uart.ar.bits.addr, p.uartRegion), "a1_router_uart_ar_in_range")
      DitDahSocFormal.assertActive(!io.plic.ar.valid | inRange(io.plic.ar.bits.addr, p.plicRegion), "a1_router_plic_ar_in_range")
      for sr <- p.stressRegion; sp <- io.stress do
        DitDahSocFormal.assertActive(!sp.aw.valid | inRange(sp.aw.bits.addr, sr), "a1_router_stress_aw_in_range")
        DitDahSocFormal.assertActive(!sp.ar.valid | inRange(sp.ar.bits.addr, sr), "a1_router_stress_ar_in_range")
      for ur <- p.ubridgeRegion; up <- io.ubridge do
        DitDahSocFormal.assertActive(!up.aw.valid | inRange(up.aw.bits.addr, ur), "a1_router_ubridge_aw_in_range")
        DitDahSocFormal.assertActive(!up.ar.valid | inRange(up.ar.bits.addr, ur), "a1_router_ubridge_ar_in_range")

      DitDahSocFormal.assertActive((wState === 0.U(2)) | (wTarget === decodeTarget(wAddr.addr)), "a1_router_w_target_decode")
      DitDahSocFormal.assertActive((rState === 0.U(2)) | (rTarget === decodeTarget(rAddr.addr)), "a1_router_r_target_decode")
      DitDahSocFormal.assertActive((wState =/= 1.U(2)) | (wTarget =/= errIdx.U(3)), "a1_router_w_addr_not_err")
      DitDahSocFormal.assertActive((rState =/= 1.U(2)) | (rTarget =/= errIdx.U(3)), "a1_router_r_addr_not_err")
      DitDahSocFormal.assertActive(rState =/= 3.U(2), "a1_router_rstate_legal")

      for (idx, s) <- slavePorts do
        val wSel = wTarget === idx.U(3)
        val rSel = rTarget === idx.U(3)
        DitDahSocFormal.assertActive(
          !wSel | ((s.w.valid === ((wState === 2.U(2)) & io.cpu.w.valid)) &
            (io.cpu.w.ready === ((wState === 2.U(2)) & s.w.ready)) &
            (!s.w.valid | ((s.w.bits.data === io.cpu.w.bits.data) &
              (s.w.bits.strb === io.cpu.w.bits.strb) & (s.w.bits.last === io.cpu.w.bits.last)))),
          s"a1_router_w_route_$idx"
        )
        DitDahSocFormal.assertActive(
          !wSel | ((s.b.ready === ((wState === 3.U(2)) & io.cpu.b.ready)) &
            (io.cpu.b.valid === ((wState === 3.U(2)) & s.b.valid)) &
            (!io.cpu.b.valid | ((io.cpu.b.bits.id === s.b.bits.id) & (io.cpu.b.bits.resp === s.b.bits.resp)))),
          s"a1_router_b_route_$idx"
        )
        DitDahSocFormal.assertActive(
          !rSel | ((s.r.ready === ((rState === 2.U(2)) & io.cpu.r.ready)) &
            (io.cpu.r.valid === ((rState === 2.U(2)) & s.r.valid)) &
            (!io.cpu.r.valid | ((io.cpu.r.bits.id === s.r.bits.id) &
              (io.cpu.r.bits.data === s.r.bits.data) &
              (io.cpu.r.bits.resp === s.r.bits.resp) &
              (io.cpu.r.bits.last === s.r.bits.last)))),
          s"a1_router_r_route_$idx"
        )

      val anySlaveAwValid = slavePorts.foldLeft[Referable[Bool]](false.B)((acc, x) => acc | x._2.aw.valid)
      val anySlaveWValid  = slavePorts.foldLeft[Referable[Bool]](false.B)((acc, x) => acc | x._2.w.valid)
      val anySlaveBReady  = slavePorts.foldLeft[Referable[Bool]](false.B)((acc, x) => acc | x._2.b.ready)
      val anySlaveArValid = slavePorts.foldLeft[Referable[Bool]](false.B)((acc, x) => acc | x._2.ar.valid)
      val anySlaveRReady  = slavePorts.foldLeft[Referable[Bool]](false.B)((acc, x) => acc | x._2.r.ready)

      DitDahSocFormal.assertActive(
        !(io.cpu.b.valid & (wTarget === errIdx.U(3))) | ((io.cpu.b.bits.resp === 3.U(2)) & (io.cpu.b.bits.id === wAddr.id)),
        "a1_router_unmapped_w_decerr"
      )
      DitDahSocFormal.assertActive(
        !(io.cpu.r.valid & (rTarget === errIdx.U(3))) |
          ((io.cpu.r.bits.resp === 3.U(2)) & (io.cpu.r.bits.id === rAddr.id) & (io.cpu.r.bits.data === 0.U(dataW))),
        "a1_router_unmapped_r_decerr"
      )
      DitDahSocFormal.assertActive(
        !(wTarget === errIdx.U(3)) | (!anySlaveAwValid & !anySlaveWValid & !anySlaveBReady),
        "a1_router_err_no_w_slave"
      )
      DitDahSocFormal.assertActive(
        !(rTarget === errIdx.U(3)) | (!anySlaveArValid & !anySlaveRReady),
        "a1_router_err_no_r_slave"
      )

      for (idx, s) <- slavePorts do
        val (awB, awW) = packAxiAddress(s.aw.bits)
        DitDahSocFormal.assertDecoupledStable(s.aw.valid, s.aw.ready, awB, awW, s"a1_router_s${idx}_aw_stable")
        val wB = s.w.bits.data.asBits ## s.w.bits.strb.asBits ## s.w.bits.last.asBits
        DitDahSocFormal.assertDecoupledStable(s.w.valid, s.w.ready, wB, dataW + dataW / 8 + 1, s"a1_router_s${idx}_w_stable")
        val (arB, arW) = packAxiAddress(s.ar.bits)
        DitDahSocFormal.assertDecoupledStable(s.ar.valid, s.ar.ready, arB, arW, s"a1_router_s${idx}_ar_stable")
      val cpuBBits = io.cpu.b.bits.id.asBits ## io.cpu.b.bits.resp.asBits
      DitDahSocFormal.assertDecoupledStable(io.cpu.b.valid, io.cpu.b.ready, cpuBBits, idW + 2, "a1_router_cpu_b_stable")
      val cpuRBits = io.cpu.r.bits.id.asBits ## io.cpu.r.bits.data.asBits ## io.cpu.r.bits.resp.asBits ## io.cpu.r.bits.last.asBits
      DitDahSocFormal.assertDecoupledStable(io.cpu.r.valid, io.cpu.r.ready, cpuRBits, idW + dataW + 3, "a1_router_cpu_r_stable")

      val afterReset = RegInit(true.B)
      afterReset := false.B
      DitDahSocFormal.assertActive(
        !afterReset | (!io.cpu.b.valid & !io.cpu.r.valid & !anySlaveAwValid & !anySlaveWValid & !anySlaveArValid),
        "a1_router_reset_valids_low"
      )

    DitDahSocFormal.cover(p.enableFormalLayers):
      for (idx, _) <- slavePorts do
        DitDahSocFormal.coverActive(io.cpu.b.valid & io.cpu.b.ready & (wTarget === idx.U(3)), s"a1_router_cover_wr_slave_$idx")
        DitDahSocFormal.coverActive(io.cpu.r.valid & io.cpu.r.ready & io.cpu.r.bits.last & (rTarget === idx.U(3)), s"a1_router_cover_rd_slave_$idx")
      DitDahSocFormal.coverActive(io.cpu.b.valid & io.cpu.b.ready & (wTarget === errIdx.U(3)), "a1_router_cover_wr_unmapped")
      DitDahSocFormal.coverActive(io.cpu.r.valid & io.cpu.r.ready & io.cpu.r.bits.last & (rTarget === errIdx.U(3)), "a1_router_cover_rd_unmapped")
      DitDahSocFormal.coverActive(io.cpu.r.valid & io.cpu.r.ready & !io.cpu.r.bits.last & (rTarget === errIdx.U(3)), "a1_router_cover_rd_unmapped_burst")

// ---------------------------------------------------------------------------
// 1b. DitDahA1MpwCore: MPW tapeout wrapper around DitDahA1Module
// ---------------------------------------------------------------------------

case class DitDahA1MpwCoreParameter(
  clockHz: Long = 40000000L,
  baudRate: Int = 115200,
  ramBytes: Long = 0x00100000L,
  ramVector: Long = 0x80000000L,
  bootRomVector: Long = 0x00010000L,
  ramNmiVector: Long = 0x80000040L,
  bootRomNmiVector: Long = 0x00010040L,
  clusterId: Int = 0,
  hartIdBase: Int = 0,
  mimpid: Long = 0x00010000L,
  jtagIdcode: Long = 0xa1000001L,
  enableStressGen: Boolean = true,
  enableUartBridge: Boolean = true,
  enableFormalLayers: Boolean = false
) extends Parameter derives ReadWriter:
  lazy val cpu: DitDahA1Parameter = AppA1Subsystem.mpw1hConfig(
    clockHz = clockHz,
    baudRate = baudRate,
    ramBytes = BigInt(ramBytes),
    jtagIdcode = jtagIdcode,
    enableStressGen = enableStressGen,
    enableUartBridge = enableUartBridge,
    enableFormalLayers = enableFormalLayers
  ).cpu

class DitDahA1MpwCoreLayers(p: DitDahA1MpwCoreParameter) extends LayerInterface(p):
  def layers = Seq(Layer("DV")) ++ (if p.cpu.enableFormalLayers then Seq(DitDahSocLayerSchema.formalLayer) else Seq.empty)

class DitDahA1MpwCoreProbe(p: DitDahA1MpwCoreParameter)
    extends DVBundle[DitDahA1MpwCoreParameter, DitDahA1MpwCoreLayers](p)

class DitDahA1MpwCoreIO(p: DitDahA1MpwCoreParameter) extends HWBundle(p):
  val clock     = Flipped(new ClockBundle)
  val aonClock  = Flipped(new ClockBundle)
  val reset     = Flipped(new ResetBundle)
  val warmReset = Flipped(new ResetBundle)
  val timeTick  = Flipped(new PulseBundle)
  val meip      = Flipped(new IrqLinesBundle(p.cpu.hartCount))
  val seip      = Option.when(p.cpu.enableSupervisorExternalInterrupt)(Flipped(new IrqLinesBundle(p.cpu.hartCount)))
  val axi       = Aligned(new AxiBundle(p.cpu.axiParameter))
  val dmaAxi    = Option.when(p.cpu.enableCoherentDmaPort)(Flipped(new AxiBundle(p.cpu.axiParameter)))
  val jtag      = Flipped(new JtagBundle)
  val dft       = Flipped(new SocDftBundle)
  val bringup   = Flipped(new SocBringupBundle)
  val power     = Aligned(new SocPowerQChannelBundle)
  val status    = Aligned(new SocA1StatusBundle)

@hwGenerator
object DitDahA1MpwCore
    extends Generator[
      DitDahA1MpwCoreParameter,
      DitDahA1MpwCoreLayers,
      DitDahA1MpwCoreIO,
      DitDahA1MpwCoreProbe
    ]:
  override def moduleName(p: DitDahA1MpwCoreParameter): String = "DitDahA1MpwCore"

  def architecture(p: DitDahA1MpwCoreParameter) =
    val io = summon[Interface[DitDahA1MpwCoreIO]]
    val cpu = DitDahA1Module.instantiate(p.cpu)

    cpu.io.clock :<= io.clock
    cpu.io.clkAlwaysOn.get := io.aonClock.clock
    cpu.io.reset :<= io.reset
    cpu.io.systemReset.get.req := io.warmReset.reset.asBool
    cpu.io.timeTick.get :<= io.timeTick
    cpu.io.meip.get :<= io.meip
    for dst <- cpu.io.seip; src <- io.seip do dst :<= src
    io.axi :<>= cpu.io.axi.get
    for dst <- cpu.io.dmaAxi; src <- io.dmaAxi do dst :<>= src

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
    dDst.clockBypass := io.dft.clockBypass

    cpu.io.resetVector.get(0) := io.bringup.bootSel.?(BigInt(p.bootRomVector).U(64), BigInt(p.ramVector).U(64))
    cpu.io.resethaltreq.get := io.bringup.resethaltreq
    cpu.io.rnmi.get(0).pending := io.bringup.nmi
    cpu.io.rnmi.get(0).cause := 1.U(63)
    cpu.io.rnmiVector.get := io.bringup.bootSel.?(BigInt(p.bootRomNmiVector).U(64), BigInt(p.ramNmiVector).U(64))
    cpu.io.clusterId.get := p.clusterId.U(8)
    cpu.io.hartIdBase.get := p.hartIdBase.U(10)
    cpu.io.mimpid.get := BigInt(p.mimpid).U(32)
    cpu.io.jtagIdcode.get := BigInt(p.jtagIdcode).U(32)

    val pwr = cpu.io.power.get
    pwr.qreqn := io.power.qreqn
    pwr.l2FlushDone := true.B
    io.power.qacceptn := pwr.qacceptn
    io.power.qdeny := pwr.qdeny
    io.power.qactive := pwr.qactive
    io.power.clockGateEn := pwr.clockGateEn

    io.status.trap := cpu.io.status.trap
    io.status.busy := cpu.io.status.busy
    io.status.sleep := cpu.io.status.sleep
    io.status.halted := cpu.io.hartHalted.get(0)
    io.status.err := cpu.io.criticalErr.get

// ---------------------------------------------------------------------------
// 2. AppA1Subsystem: Native Syntheke A1 Application Subsystem
//    Reuses DitDahA1Module, DitDahA1SynthekePlic, DitDahA1Uart16550, and
//    DitDahA1StressGen directly from deps/ditdah-a1 + DitDahUartBridge from soc/src/ip.
// ---------------------------------------------------------------------------

final case class AppA1Config(
  moduleName: String = "DitDahAppA1",
  cpu: DitDahA1Parameter,
  clockHz: Long = 40000000L,
  timebaseHz: Long = 1000000L,
  baudRate: Int = 115200,
  memRegions: Vector[AddressRange] = Vector(
    AddressRange("bootrom", BigInt("00010000", 16), BigInt("00010000", 16)),
    AddressRange("ram", BigInt("80000000", 16), BigInt("00100000", 16))
  ),
  uartRegion: AddressRange = AddressRange("uart0", BigInt("10000000", 16), BigInt("1000", 16)),
  plicRegion: AddressRange = AddressRange("plic", BigInt("0c000000", 16), BigInt("04000000", 16)),
  stressRegion: Option[AddressRange] = Some(AddressRange("stress_gen", BigInt("10010000", 16), BigInt("1000", 16))),
  ubridgeRegion: Option[AddressRange] = Some(AddressRange("uart_bridge", BigInt("10020000", 16), BigInt("1000", 16))),
  stressIrqCount: Int = 4,
  exposeUbridgeTaps: Boolean = false,
  enableFormalLayers: Boolean = false
)

final case class AppA1Ports(
  clock: InwardBoundary[ClockProtocol.type],
  reset: InwardBoundary[ResetProtocol.type],
  mem: OutwardBoundary[Axi4Protocol.type],
  uart0: OutwardBoundary[UartProtocol.type],
  status: OutwardBoundary[SocStatusProtocol.type],
  ubridgeCh0: Vector[InwardBoundary[UartTapByteProtocol.type]],
  ubridgeCh1: Vector[InwardBoundary[UartTapByteProtocol.type]]
)

final case class AppA1Hierarchical(
  resolved: ResolvedDesign[AppA1Ports],
  clkInput: DomainInput[ClockDomain.type],
  rstInput: DomainInput[ResetDomain.type]
)

object AppA1Subsystem:
  val ubridgeBase: BigInt = BigInt("10020000", 16)

  def socMemoryRegions(ramBytes: BigInt, enableStressGen: Boolean, enableUartBridge: Boolean): Seq[MemoryRegion] =
    val base = DitDahA1SynthekeFpga.standardMemoryRegions(ramBytes, enableStressGen = enableStressGen)
    val extraUbridge = Option.when(enableUartBridge)(
      MemoryRegion(
        base = ubridgeBase,
        size = BigInt("1000", 16),
        readable = true,
        writable = true,
        executable = false,
        device = true,
        atomic = false,
        dataCacheable = false
      )
    )
    base ++ extraUbridge

  def sim1hConfig(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    ramBytes: BigInt = BigInt("00100000", 16),
    enableStressGen: Boolean = true,
    enableUartBridge: Boolean = true,
    exposeUbridgeTaps: Boolean = false,
    enableFormalLayers: Boolean = false,
    chiInterconnect: Boolean = false,
    chiTopology: String = "Crossbar",
    chiPipelineStages: Int = 1,
    chiLCreditDepth: Int = 4
  ): AppA1Config =
    val base0 =
      if enableStressGen then DitDahA1SynthekeFpga.simStressConfig(1, clockHz, baudRate, ramBytes)
      else DitDahA1SynthekeFpga.sim1hConfig(clockHz, baudRate, ramBytes)
    val base =
      if chiInterconnect then
        DitDahA1SynthekeFpga.withChiInterconnect(base0, chiTopology, chiPipelineStages, chiLCreditDepth)
      else base0
    val cpu = base.cpu.copy(
      memoryRegions = socMemoryRegions(ramBytes, enableStressGen, enableUartBridge),
      enableFormalLayers = enableFormalLayers
    )
    cpu.validateRtl()
    AppA1Config(
      cpu = cpu,
      clockHz = clockHz,
      baudRate = baudRate,
      memRegions = base.memRegions,
      uartRegion = base.uartRegion,
      plicRegion = base.plicRegion,
      stressRegion = Option.when(enableStressGen)(base.stressRegion),
      ubridgeRegion = Option.when(enableUartBridge)(AddressRange("uart_bridge", ubridgeBase, BigInt("1000", 16))),
      stressIrqCount = if enableStressGen then base.stressIrqCount else 0,
      exposeUbridgeTaps = exposeUbridgeTaps,
      enableFormalLayers = enableFormalLayers
    )

  def mpw1hConfig(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    ramBytes: BigInt = BigInt("00100000", 16),
    jtagIdcode: Long = 0xa1000001L,
    enableStressGen: Boolean = true,
    enableUartBridge: Boolean = true,
    exposeUbridgeTaps: Boolean = true,
    enableFormalLayers: Boolean = false
  ): AppA1Config =
    val base =
      if enableStressGen then DitDahA1SynthekeFpga.simStressConfig(1, clockHz, baudRate, ramBytes)
      else DitDahA1SynthekeFpga.sim1hConfig(clockHz, baudRate, ramBytes)
    val cpu = base.cpu.copy(
      chiInterconnect = false,
      enableJtag = true,
      jtagIdcode = Some(jtagIdcode),
      debugBase = Some(BigInt("00000000", 16)),
      enableDft = true,
      enableAlwaysOnClock = true,
      enablePowerControl = true,
      enableBootStraps = true,
      enableCoreStatus = true,
      enableSmrnmi = true,
      rnmiVector = DitDahA1SynthekeFpga.defaultRamBase + BigInt("40", 16),
      enableExternalResetVector = true,
      memoryRegions = socMemoryRegions(ramBytes, enableStressGen, enableUartBridge),
      enableFormalLayers = enableFormalLayers
    )
    cpu.validateRtl()
    AppA1Config(
      cpu = cpu,
      clockHz = clockHz,
      baudRate = baudRate,
      memRegions = base.memRegions,
      uartRegion = base.uartRegion,
      plicRegion = base.plicRegion,
      stressRegion = Option.when(enableStressGen)(base.stressRegion),
      ubridgeRegion = Option.when(enableUartBridge)(AddressRange("uart_bridge", ubridgeBase, BigInt("1000", 16))),
      stressIrqCount = if enableStressGen then base.stressIrqCount else 0,
      exposeUbridgeTaps = exposeUbridgeTaps,
      enableFormalLayers = enableFormalLayers
    )

  def vu13p4hStressConfig(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    ramBytes: BigInt = BigInt("02800000", 16),
    enableFormalLayers: Boolean = false,
    chiInterconnect: Boolean = false,
    chiTopology: String = "Crossbar",
    chiPipelineStages: Int = 1,
    chiLCreditDepth: Int = 4
  ): AppA1Config =
    val base0 = DitDahA1SynthekeFpga.vu13p4hStressConfig(clockHz, baudRate, ramBytes)
    val base =
      if chiInterconnect then
        DitDahA1SynthekeFpga.withChiInterconnect(base0, chiTopology, chiPipelineStages, chiLCreditDepth)
      else base0
    val cpu = base.cpu.copy(enableFormalLayers = enableFormalLayers)
    cpu.validateRtl()
    AppA1Config(
      moduleName = "DitDahSocVu13p4hRvvStress",
      cpu = cpu,
      clockHz = clockHz,
      baudRate = baudRate,
      memRegions = base.memRegions,
      uartRegion = base.uartRegion,
      plicRegion = base.plicRegion,
      stressRegion = Some(base.stressRegion),
      ubridgeRegion = None,
      stressIrqCount = base.stressIrqCount,
      exposeUbridgeTaps = false,
      enableFormalLayers = enableFormalLayers
    )

  private val clkDef       = zaozi(DitDahFanoutClk)
  private val rstDef       = zaozi(DitDahFanoutRst)
  private val timebaseDef  = zaozi(DitDahSocTimebase)
  private val cpuDef       = zaozi(DitDahA1Module)
  private val routerDef    = zaozi(DitDahA1SocAxiRouter)
  private val uartDef      = zaozi(DitDahA1Uart16550)
  private val plicDef      = zaozi(DitDahA1SynthekePlic)
  private val stressGenDef = zaozi(DitDahA1StressGen)
  private val ubridgeDef   = zaozi(DitDahUartBridge)
  private val tieOffDef    = zaozi(DitDahUartTapTieOff)

  private def buildCore(cfg: AppA1Config, standalone: Boolean): (Wrapper[AppA1Ports], () => Option[DomainInput[ClockDomain.type]], () => Option[DomainInput[ResetDomain.type]]) =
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
      val axiShape = Axi4Protocol.Shape(
        addressBits = cfg.cpu.physicalAddressBits,
        dataBits = cfg.cpu.axiDataBits,
        idBits = cfg.cpu.axiIdBits
      )
      val hartCount = cfg.cpu.hartCount
      val hasSeip = cfg.cpu.enableSupervisorExternalInterrupt
      val hasDma = cfg.cpu.enableCoherentDmaPort
      val hasStress = cfg.stressRegion.nonEmpty
      val hasUbridge = cfg.ubridgeRegion.nonEmpty
      require(!hasStress || hasDma, "DitDahA1StressGen requires cpu.enableCoherentDmaPort")
      val cpuBurstLen = math.max(1, 512 / cfg.cpu.axiDataBits)
      val cpuExclusive = cfg.cpu.enableA && !cfg.cpu.clusterInterconnect
      val fanoutCount = 5 + (if hasStress then 1 else 0) + (if hasUbridge then 1 else 0)

      val clkDist = generator(clkDef)(using name = "a1_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = outward(ClockProtocol).derive(in)(Right(_))
        val o5 = Option.when(fanoutCount >= 6)(outward(ClockProtocol).derive(in)(Right(_)))
        val o6 = Option.when(fanoutCount >= 7)(outward(ClockProtocol).derive(in)(Right(_)))
        parameters { edge =>
          Right(DitDahFanoutClkParameter(edge(in).frequencyHz.getOrElse(cfg.clockHz), outputs = fanoutCount))
        }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }

      val rstDist = generator(rstDef)(using name = "a1_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        val o4 = outward(ResetProtocol).derive(in)(Right(_))
        val o5 = Option.when(fanoutCount >= 6)(outward(ResetProtocol).derive(in)(Right(_)))
        val o6 = Option.when(fanoutCount >= 7)(outward(ResetProtocol).derive(in)(Right(_)))
        parameters { edge =>
          val r = edge(in)
          Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, outputs = fanoutCount))
        }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }

      val timebase = generator(timebaseDef)(using name = "a1_timebase") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val pulse = outward(PulseProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), PulseProtocol.Facts(cf, rf, cfg.timebaseHz)))
            case _ => Left("A1 timebase requires bound clock and reset")
        }
        parameters { edge =>
          val p = edge(pulse)
          Right(DitDahSocTimebaseParameter(p.clockHz.getOrElse(cfg.clockHz), p.targetHz, cfg.enableFormalLayers))
        }
        (clock = clock, reset = reset, pulse = pulse)
      }

      val cpu = generator(cpuDef)(using name = "a1_cpu") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val timeTick = inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, cfg.timebaseHz)))
        val meip = inward(InterruptProtocol).fixed(Endpoint(hartCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val seip = Option.when(hasSeip)(
          inward(InterruptProtocol).fixed(Endpoint(hartCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        )
        val axi = outward(Axi4Protocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) =>
              Right(Endpoint(axiShape, Axi4Protocol.MasterFacts(cf, rf, maxBurstLen = cpuBurstLen, supportsExclusive = cpuExclusive)))
            case _ => Left("A1 CPU AXI requires bound clock and reset")
        }
        val dmaAxi = Option.when(hasDma)(
          inward(Axi4Protocol).fixed(
            Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, cfg.memRegions, maxBurstLen = 16, supportsExclusive = false))
          )
        )
        val status = outward(SocStatusProtocol).derive(clock) { c =>
          c.facts.toRight("A1 status requires clock").map(cf => Endpoint((), SocStatusProtocol.Facts(cf)))
        }
        parameters { _ => Right(cfg.cpu) }
        (clock = clock, reset = reset, timeTick = timeTick, meip = meip, seip = seip, axi = axi, dmaAxi = dmaAxi, status = status)
      }

      val router = generator(routerDef)(using name = "a1_router") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val cpu = inward(Axi4Protocol)
        val mem = outward(Axi4Protocol)
        val uart = outward(Axi4Protocol)
        val plic = outward(Axi4Protocol)
        val stress = Option.when(hasStress)(outward(Axi4Protocol))
        val ubridge = Option.when(hasUbridge)(outward(Axi4Protocol))

        val memPort = mem.derive(cpu)(Axi4Protocol.forwardMaster)
        val uartPort = uart.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false))))
        val plicPort = plic.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false))))
        val stressPort = stress.map(_.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false)))))
        val ubridgePort = ubridge.map(_.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false)))))

        val clintRegs = cfg.cpu.localInterruptBase.map(b => AddressRange("clint", b, DitDahA1SynthekeFpga.defaultClintSize)).toVector
        val cpuPort = (stressPort, ubridgePort) match
          case (Some(st), Some(ub)) =>
            cpu.derive((memPort, uartPort, plicPort, st, ub)) { case (m, u, p, s, b) =>
              Axi4Protocol.mergeSlaveFacts(axiShape, sysClk, sysRst, Seq(m, u, p, s, b), clintRegs)
            }
          case (Some(st), None) =>
            cpu.derive((memPort, uartPort, plicPort, st)) { case (m, u, p, s) =>
              Axi4Protocol.mergeSlaveFacts(axiShape, sysClk, sysRst, Seq(m, u, p, s), clintRegs)
            }
          case (None, Some(ub)) =>
            cpu.derive((memPort, uartPort, plicPort, ub)) { case (m, u, p, b) =>
              Axi4Protocol.mergeSlaveFacts(axiShape, sysClk, sysRst, Seq(m, u, p, b), clintRegs)
            }
          case (None, None) =>
            cpu.derive((memPort, uartPort, plicPort)) { case (m, u, p) =>
              Axi4Protocol.mergeSlaveFacts(axiShape, sysClk, sysRst, Seq(m, u, p), clintRegs)
            }

        parameters { edge =>
          val c = edge(cpuPort)
          Right(
            DitDahA1SocAxiRouterParameter(
              addressBits = c.addressBits,
              dataBits = c.dataBits,
              idBits = c.idBits,
              uartRegion = edge(uartPort).regions.head,
              plicRegion = edge(plicPort).regions.head,
              stressRegion = stressPort.map(s => edge(s).regions.head),
              ubridgeRegion = ubridgePort.map(u => edge(u).regions.head),
              memRegions = edge(memPort).regions,
              enableFormalLayers = cfg.enableFormalLayers
            )
          )
        }
        (clock = clock, reset = reset, cpu = cpuPort, mem = memPort, uart = uartPort, plic = plicPort, stress = stressPort, ubridge = ubridgePort)
      }

      val uart = generator(uartDef)(using name = "a1_uart0") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(
          Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(cfg.uartRegion), maxBurstLen = 256))
        )
        val serial = outward(UartProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) =>
              Right(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, flowControl = false), UartProtocol.DeviceFacts(cf, rf, cfg.baudRate, oversample = 16)))
            case _ => Left("A1 UART requires bound clock and reset")
        }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A1 UART IRQ requires bound clock and reset")
        }
        parameters { edge =>
          val a = edge(axi)
          val s = edge(serial)
          Right(
            DitDahA1Uart16550Parameter(
              addressBits = a.addressBits,
              dataBits = a.dataBits,
              idBits = a.idBits,
              clockHz = s.clockHz.getOrElse(cfg.clockHz),
              defaultBaud = s.baudRate,
              regShift = 2,
              enableFormalLayers = cfg.enableFormalLayers
            )
          )
        }
        (clock = clock, reset = reset, axi = axi, serial = serial, irq = irq)
      }

      val plic = generator(plicDef)(using name = "a1_plic") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(
          Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(cfg.plicRegion), maxBurstLen = 256))
        )
        val uartIrq = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val stressIrq = Option.when(hasStress)(
          inward(InterruptProtocol).fixed(Endpoint(cfg.stressIrqCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        )
        val meip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(hartCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("PLIC MEIP requires bound clock and reset")
        }
        val seip = Option.when(hasSeip)(
          outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
            (c.facts, r.facts) match
              case (Some(cf), Some(rf)) => Right(Endpoint(hartCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
              case _ => Left("PLIC SEIP requires bound clock and reset")
          }
        )
        parameters { edge =>
          val a = edge(axi)
          Right(
            DitDahA1SynthekePlicParameter(
              addressBits = a.addressBits,
              dataBits = a.dataBits,
              idBits = a.idBits,
              hartCount = edge(meip).lines,
              enableSupervisorExternalInterrupt = hasSeip,
              plicBase = a.regions.head.base,
              plicSources = cfg.cpu.plicSources,
              plicPriorityBits = cfg.cpu.plicPriorityBits,
              stressIrqCount = if hasStress then cfg.stressIrqCount else 0,
              enableFormalLayers = cfg.enableFormalLayers
            )
          )
        }
        (clock = clock, reset = reset, axi = axi, uartIrq = uartIrq, stressIrq = stressIrq, meip = meip, seip = seip)
      }

      val stressOpt = cfg.stressRegion.map { stReg =>
        generator(stressGenDef)(using name = "a1_stress_gen") {
          val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
          val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
          val ctrl = inward(Axi4Protocol).fixed(
            Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(stReg), maxBurstLen = 256))
          )
          val dma = outward(Axi4Protocol).derive((clock, reset)) { case (c, r) =>
            (c.facts, r.facts) match
              case (Some(cf), Some(rf)) =>
                Right(Endpoint(axiShape, Axi4Protocol.MasterFacts(cf, rf, maxBurstLen = 16, supportsExclusive = false)))
              case _ => Left("StressGen DMA requires bound clock and reset")
          }
          val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
            (c.facts, r.facts) match
              case (Some(cf), Some(rf)) => Right(Endpoint(cfg.stressIrqCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
              case _ => Left("StressGen IRQ requires bound clock and reset")
          }
          parameters { edge =>
            val c = edge(ctrl)
            val d = edge(dma)
            val q = edge(irq)
            Right(
              DitDahA1StressGenParameter(
                addressBits = c.addressBits,
                ctrlDataBits = c.dataBits,
                ctrlIdBits = c.idBits,
                dmaDataBits = d.dataBits,
                dmaIdBits = d.idBits,
                numIrqs = q.lines,
                maxOutstanding = math.max(1, cfg.cpu.dmaMaxOutstanding),
                enableFormalLayers = cfg.enableFormalLayers
              )
            )
          }
          (clock = clock, reset = reset, ctrl = ctrl, dma = dma, irq = irq)
        }
      }

      val ubridgeOpt = cfg.ubridgeRegion.map { ubReg =>
        generator(ubridgeDef)(using name = "a1_uart_bridge") {
          val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
          val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
          val axi = inward(Axi4Protocol).fixed(
            Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(ubReg), maxBurstLen = 256))
          )
          val ch0 = inward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
          val ch1 = inward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
          parameters { edge =>
            val a = edge(axi)
            Right(
              DitDahUartBridgeParameter(
                addressBits = a.addressBits,
                dataBits = a.dataBits,
                idBits = a.idBits,
                baseAddress = ubReg.base.toLong,
                enableFormalLayers = cfg.enableFormalLayers
              )
            )
          }
          (clock = clock, reset = reset, axi = axi, ch0 = ch0, ch1 = ch1)
        }
      }

      // Clocks and resets
      cpu.clock      <-- clkDist.o0
      router.clock   <-- clkDist.o1
      uart.clock     <-- clkDist.o2
      plic.clock     <-- clkDist.o3
      timebase.clock <-- clkDist.o4
      cpu.reset      <-- rstDist.o0
      router.reset   <-- rstDist.o1
      uart.reset     <-- rstDist.o2
      plic.reset     <-- rstDist.o3
      timebase.reset <-- rstDist.o4

      (stressOpt, ubridgeOpt) match
        case (Some(st), Some(ub)) =>
          st.clock <-- clkDist.o5.get; st.reset <-- rstDist.o5.get
          ub.clock <-- clkDist.o6.get; ub.reset <-- rstDist.o6.get
        case (Some(st), None) =>
          st.clock <-- clkDist.o5.get; st.reset <-- rstDist.o5.get
        case (None, Some(ub)) =>
          ub.clock <-- clkDist.o5.get; ub.reset <-- rstDist.o5.get
        case (None, None) => ()

      // Fabric, DMA, and PLIC interrupts
      cpu.timeTick <-- timebase.pulse
      router.cpu   <-- cpu.axi
      uart.axi     <-- router.uart
      plic.axi     <-- router.plic
      for st <- stressOpt; rSt <- router.stress do st.ctrl <-- rSt
      for st <- stressOpt; dmaIn <- cpu.dmaAxi do dmaIn <-- st.dma
      for ub <- ubridgeOpt; rUb <- router.ubridge do ub.axi <-- rUb

      plic.uartIrq <-- uart.irq
      for st <- stressOpt; pSt <- plic.stressIrq do pSt <-- st.irq
      cpu.meip <-- plic.meip
      for sIn <- cpu.seip; sOut <- plic.seip do sIn <-- sOut

      // UART bridge taps: expose hierarchically or tie off cleanly for standalone A1
      val (ubCh0B, ubCh1B) = ubridgeOpt match
        case Some(ub) if cfg.exposeUbridgeTaps =>
          (
            Vector(ub.ch0.boundary(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))(using name = "ubridgeCh0")),
            Vector(ub.ch1.boundary(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))(using name = "ubridgeCh1"))
          )
        case Some(ub) =>
          val tieOff = generator(tieOffDef)(using name = "a1_ubridge_tieoff") {
            val ch0 = outward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
            val ch1 = outward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
            parameters { _ => Right(DitDahUartTapTieOffParameter()) }
            (ch0 = ch0, ch1 = ch1)
          }
          ub.ch0 <-- tieOff.ch0
          ub.ch1 <-- tieOff.ch1
          (Vector.empty, Vector.empty)
        case None =>
          (Vector.empty, Vector.empty)

      val clockB = clkDist.in.boundary(Endpoint((), sysClk))(using name = "clock")
      val resetB = rstDist.in.boundary(Endpoint(rstShape, sysRst))(using name = "reset")
      val memB = router.mem.boundary(
        Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, cfg.memRegions, maxBurstLen = 256, supportsExclusive = cpuExclusive))
      )(using name = "mem")
      val uartB = uart.serial.boundary(
        Endpoint(UartProtocol.Shape(8, UartParity.None, 1, flowControl = false), UartProtocol.PeerFacts(cfg.baudRate))
      )(using name = "uart0")
      val statusB = cpu.status.boundary(Endpoint((), SocStatusProtocol.Facts(sysClk)))(using name = "status")

      AppA1Ports(clockB, resetB, memB, uartB, statusB, ubCh0B, ubCh1B)
    }
    (w, () => clkInOpt, () => rstInOpt)

  def build(cfg: AppA1Config): Wrapper[AppA1Ports] =
    buildCore(cfg, standalone = true)._1
