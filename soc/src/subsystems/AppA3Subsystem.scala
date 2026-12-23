// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc.subsystems

import com.vowstar.ditdah.a1.{
  Axi5Bundle as A1Axi5Bundle,
  Axi5Parameter as A1Axi5Parameter,
  Axi5WriteAddress as A1Axi5WriteAddress,
  AxiAddress as A1AxiAddress,
  AxiBundle as A1AxiBundle,
  AxiParameter as A1AxiParameter,
  DitDahA1StressGen,
  DitDahA1StressGenParameter,
  DitDahA1SynthekePlic,
  DitDahA1SynthekePlicParameter,
  DitDahA1Uart16550,
  DitDahA1Uart16550Parameter
}
import com.vowstar.ditdah.a3.{
  DitDahA3Clint,
  DitDahA3Cluster,
  DitDahA3Module,
  DitDahA3Parameter,
  MemoryRegion as A3MemoryRegion,
  given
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

given mainargs.TokensReader.Simple[DitDahA3Parameter] with
  def shortName = "DitDahA3Parameter"
  def read(strs: Seq[String]) = Right(upickle.default.read[DitDahA3Parameter](strs.head))

class DitDahA3SocStatusBundle extends Bundle:
  val trap:  BundleField[Bool] = Aligned(Bool())
  val busy:  BundleField[Bool] = Aligned(Bool())
  val sleep: BundleField[Bool] = Aligned(Bool())

// ---------------------------------------------------------------------------
// 1. DitDahA3SingleCore: Wraps DitDahA3Module + DitDahA3Clint on 128-bit AXI4
// ---------------------------------------------------------------------------

case class DitDahA3SingleCoreParameter(
  cpu: DitDahA3Parameter,
  clintBase: Long = 0x02000000L,
  clintSize: Long = 0x00010000L
) extends Parameter derives ReadWriter:
  require(cpu.hartCount == 1, "DitDahA3SingleCore requires hartCount == 1")
  require(!cpu.chiInterconnect, "DitDahA3SingleCore requires chiInterconnect == false")
  require(cpu.l2CacheBytes == 0, "DitDahA3SingleCore requires l2CacheBytes == 0")
  def axiParameter: A1AxiParameter = A1AxiParameter(cpu.physicalAddressBits, cpu.axiDataBits, cpu.axiIdBits)

class DitDahA3SingleCoreLayers(p: DitDahA3SingleCoreParameter) extends LayerInterface(p):
  def layers = Seq.empty

class DitDahA3SingleCoreProbe(p: DitDahA3SingleCoreParameter)
    extends DVBundle[DitDahA3SingleCoreParameter, DitDahA3SingleCoreLayers](p)

class DitDahA3SingleCoreIO(p: DitDahA3SingleCoreParameter) extends HWBundle(p):
  val clock  = Flipped(new ClockBundle)
  val reset  = Flipped(new ResetBundle)
  val meip   = Flipped(new IrqLinesBundle(1))
  val seip   = Flipped(new IrqLinesBundle(1))
  val axi    = Aligned(new A1AxiBundle(p.axiParameter))
  val status = Aligned(new DitDahA3SocStatusBundle)

@hwGenerator
object DitDahA3SingleCore
    extends Generator[
      DitDahA3SingleCoreParameter,
      DitDahA3SingleCoreLayers,
      DitDahA3SingleCoreIO,
      DitDahA3SingleCoreProbe
    ]:
  override def moduleName(p: DitDahA3SingleCoreParameter): String = "DitDahA3SingleCore"

  def architecture(p: DitDahA3SingleCoreParameter) =
    val io = summon[Interface[DitDahA3SingleCoreIO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val coreParam = p.cpu.copy(enableTrace = false, enableFormalLayers = false)
    val cpu = DitDahA3Module.instantiate(coreParam)
    val clint = DitDahA3Clint.instantiate(coreParam)

    val paW = p.cpu.physicalAddressBits
    val cpuIdW = p.cpu.axiIdBits
    val clintIdW = coreParam.axi5Parameter.idBits
    val dataW = p.cpu.axiDataBits
    val strbW = dataW / 8

    def extToClintId(id: Referable[UInt])(using Block): Referable[UInt] =
      if clintIdW == cpuIdW then id else (0.B(clintIdW - cpuIdW) ## id.asBits).asUInt

    def isClint(addr: Referable[UInt])(using Block): Referable[Bool] =
      (addr >= BigInt(p.clintBase).U(paW)) & (addr <= BigInt(p.clintBase + p.clintSize - 1L).U(paW))

    clint.io.clock := io.clock.clock
    clint.io.reset := io.reset.reset

    cpu.io.clock        := io.clock.clock
    cpu.io.reset        := io.reset.reset
    cpu.io.hartId       := 0.U(64)
    cpu.io.timeValue    := clint.io.timeValue
    cpu.io.irqSoftware  := clint.io.irqSoftware.asBits.bit(0)
    cpu.io.irqTimer     := clint.io.irqTimer.asBits.bit(0)
    cpu.io.irqExternalM := io.meip.lines.asBits.bit(0)
    cpu.io.irqExternalS := io.seip.lines.asBits.bit(0)
    cpu.io.alwaysOnClock.foreach(_ := io.clock.clock)
    cpu.io.resetVectorStrap.foreach(_ := coreParam.resetVector.U(64))
    cpu.io.rnmi.foreach(_ := false.B)
    cpu.io.qChannel.foreach { q =>
      q.qreqn       := true.B
      q.l2FlushDone := true.B
    }
    cpu.io.dft.foreach { d =>
      d.dftScanEnable  := false.B
      d.dftClockBypass := false.B
      d.dftResetBypass := false.B
      d.dftMbistMode   := false.B
    }
    cpu.io.debugCtrl.foreach { dc =>
      dc.haltReq      := false.B
      dc.resumeReq    := false.B
      dc.ackHaveReset := false.B
      dc.resetHaltReq := false.B
    }
    cpu.io.debugReg.foreach { dr =>
      dr.valid := false.B
      dr.write := false.B
      dr.regno := 0.U(16)
      dr.size  := 0.U(3)
      dr.wdata := 0.U(64)
    }

    // Write splitter FSM: 0=IDLE, 1=AW, 2=W, 3=B
    val wState = RegInit(0.U(2))
    val wToClint = RegInit(false.B)
    val wAddr = RegInit(0.U(paW))
    val wId = RegInit(0.U(cpuIdW))
    val wLen = RegInit(0.U(8))
    val wSize = RegInit(0.U(3))
    val wBurst = RegInit(0.U(2))

    cpu.io.axi.aw.ready := wState === 0.U(2)

    clint.io.axi.aw.valid      := (wState === 1.U(2)) & wToClint
    clint.io.axi.aw.bits.id    := extToClintId(wId)
    clint.io.axi.aw.bits.addr  := wAddr
    clint.io.axi.aw.bits.len   := wLen
    clint.io.axi.aw.bits.size  := wSize
    clint.io.axi.aw.bits.burst := wBurst
    clint.io.axi.aw.bits.lock  := false.B
    clint.io.axi.aw.bits.cache := 0.U(4)
    clint.io.axi.aw.bits.prot  := 0.U(3)
    clint.io.axi.aw.bits.qos   := 0.U(4)
    clint.io.axi.aw.bits.region.foreach(_ := 0.U(4))

    io.axi.aw.valid      := (wState === 1.U(2)) & !wToClint
    io.axi.aw.bits.id    := wId
    io.axi.aw.bits.addr  := wAddr
    io.axi.aw.bits.len   := wLen
    io.axi.aw.bits.size  := wSize
    io.axi.aw.bits.burst := wBurst
    io.axi.aw.bits.lock  := false.B
    io.axi.aw.bits.cache := 0.U(4)
    io.axi.aw.bits.prot  := 0.U(3)
    io.axi.aw.bits.qos   := 0.U(4)
    io.axi.aw.bits.region.foreach(_ := 0.U(4))

    clint.io.axi.w.valid     := (wState === 2.U(2)) & wToClint & cpu.io.axi.w.valid
    clint.io.axi.w.bits.data := cpu.io.axi.w.bits.data.asUInt
    clint.io.axi.w.bits.strb := cpu.io.axi.w.bits.strb.asUInt
    clint.io.axi.w.bits.last := cpu.io.axi.w.bits.last

    io.axi.w.valid     := (wState === 2.U(2)) & !wToClint & cpu.io.axi.w.valid
    io.axi.w.bits.data := cpu.io.axi.w.bits.data.asUInt
    io.axi.w.bits.strb := cpu.io.axi.w.bits.strb.asUInt
    io.axi.w.bits.last := cpu.io.axi.w.bits.last

    cpu.io.axi.w.ready := (wState === 2.U(2)) & wToClint.?(clint.io.axi.w.ready, io.axi.w.ready)

    clint.io.axi.b.ready := (wState === 3.U(2)) & wToClint & cpu.io.axi.b.ready
    io.axi.b.ready       := (wState === 3.U(2)) & !wToClint & cpu.io.axi.b.ready

    cpu.io.axi.b.valid     := (wState === 3.U(2)) & wToClint.?(clint.io.axi.b.valid, io.axi.b.valid)
    cpu.io.axi.b.bits.id   := wToClint.?(clint.io.axi.b.bits.id.asBits.bits(cpuIdW - 1, 0).asUInt, io.axi.b.bits.id)
    cpu.io.axi.b.bits.resp := wToClint.?(clint.io.axi.b.bits.resp.asBits, io.axi.b.bits.resp.asBits)

    val selAwReady = wToClint.?(clint.io.axi.aw.ready, io.axi.aw.ready)
    when(wState === 0.U(2)) {
      when(cpu.io.axi.aw.valid) {
        wToClint := isClint(cpu.io.axi.aw.bits.addr)
        wAddr    := cpu.io.axi.aw.bits.addr
        wId      := cpu.io.axi.aw.bits.id
        wLen     := cpu.io.axi.aw.bits.len
        wSize    := cpu.io.axi.aw.bits.size
        wBurst   := cpu.io.axi.aw.bits.burst.asUInt
        wState   := 1.U(2)
      }
    }.otherwise {
      when(wState === 1.U(2)) {
        when(selAwReady) { wState := 2.U(2) }
      }.otherwise {
        when(wState === 2.U(2)) {
          when(cpu.io.axi.w.valid & cpu.io.axi.w.ready & cpu.io.axi.w.bits.last) { wState := 3.U(2) }
        }.otherwise {
          when(cpu.io.axi.b.valid & cpu.io.axi.b.ready) { wState := 0.U(2) }
        }
      }
    }

    // Read splitter FSM: 0=IDLE, 1=AR, 2=R
    val rState = RegInit(0.U(2))
    val rToClint = RegInit(false.B)
    val rAddr = RegInit(0.U(paW))
    val rId = RegInit(0.U(cpuIdW))
    val rLen = RegInit(0.U(8))
    val rSize = RegInit(0.U(3))
    val rBurst = RegInit(0.U(2))

    cpu.io.axi.ar.ready := rState === 0.U(2)

    clint.io.axi.ar.valid      := (rState === 1.U(2)) & rToClint
    clint.io.axi.ar.bits.id    := extToClintId(rId)
    clint.io.axi.ar.bits.addr  := rAddr
    clint.io.axi.ar.bits.len   := rLen
    clint.io.axi.ar.bits.size  := rSize
    clint.io.axi.ar.bits.burst := rBurst
    clint.io.axi.ar.bits.lock  := false.B
    clint.io.axi.ar.bits.cache := 0.U(4)
    clint.io.axi.ar.bits.prot  := 0.U(3)
    clint.io.axi.ar.bits.qos   := 0.U(4)
    clint.io.axi.ar.bits.region.foreach(_ := 0.U(4))

    io.axi.ar.valid      := (rState === 1.U(2)) & !rToClint
    io.axi.ar.bits.id    := rId
    io.axi.ar.bits.addr  := rAddr
    io.axi.ar.bits.len   := rLen
    io.axi.ar.bits.size  := rSize
    io.axi.ar.bits.burst := rBurst
    io.axi.ar.bits.lock  := false.B
    io.axi.ar.bits.cache := 0.U(4)
    io.axi.ar.bits.prot  := 0.U(3)
    io.axi.ar.bits.qos   := 0.U(4)
    io.axi.ar.bits.region.foreach(_ := 0.U(4))

    clint.io.axi.r.ready := (rState === 2.U(2)) & rToClint & cpu.io.axi.r.ready
    io.axi.r.ready       := (rState === 2.U(2)) & !rToClint & cpu.io.axi.r.ready

    val selRLast = rToClint.?(clint.io.axi.r.bits.last, io.axi.r.bits.last)
    cpu.io.axi.r.valid     := (rState === 2.U(2)) & rToClint.?(clint.io.axi.r.valid, io.axi.r.valid)
    cpu.io.axi.r.bits.id   := rToClint.?(clint.io.axi.r.bits.id.asBits.bits(cpuIdW - 1, 0).asUInt, io.axi.r.bits.id)
    cpu.io.axi.r.bits.data := rToClint.?(clint.io.axi.r.bits.data.asBits, io.axi.r.bits.data.asBits)
    cpu.io.axi.r.bits.resp := rToClint.?(clint.io.axi.r.bits.resp.asBits, io.axi.r.bits.resp.asBits)
    cpu.io.axi.r.bits.last := selRLast

    val selArReady = rToClint.?(clint.io.axi.ar.ready, io.axi.ar.ready)
    when(rState === 0.U(2)) {
      when(cpu.io.axi.ar.valid) {
        rToClint := isClint(cpu.io.axi.ar.bits.addr)
        rAddr    := cpu.io.axi.ar.bits.addr
        rId      := cpu.io.axi.ar.bits.id
        rLen     := cpu.io.axi.ar.bits.len
        rSize    := cpu.io.axi.ar.bits.size
        rBurst   := cpu.io.axi.ar.bits.burst.asUInt
        rState   := 1.U(2)
      }
    }.otherwise {
      when(rState === 1.U(2)) {
        when(selArReady) { rState := 2.U(2) }
      }.otherwise {
        when(cpu.io.axi.r.valid & cpu.io.axi.r.ready & selRLast) { rState := 0.U(2) }
      }
    }

    io.status.trap  := cpu.io.status.trapped
    io.status.busy  := cpu.io.status.busy
    io.status.sleep := cpu.io.coreSleeping.getOrElse(false.B)

// ---------------------------------------------------------------------------
// 2. DitDahA3AxiMemArbiter: 2-to-1 AXI4 arbiter (CPU mem + StressGen DMA -> mem)
// ---------------------------------------------------------------------------

case class DitDahA3AxiMemArbiterParameter(
  addressBits: Int = 48,
  dataBits: Int = 128,
  idBits: Int = 2,
  m1AddressBits: Int = 48,
  m1DataBits: Int = 128
) extends Parameter derives ReadWriter:
  require(addressBits >= 32 && addressBits <= 56)
  require(m1AddressBits >= 32 && m1AddressBits <= addressBits)
  require(Set(64, 128, 256, 512).contains(dataBits))
  require(m1DataBits == dataBits || (dataBits == 128 && m1DataBits == 64))
  require(idBits >= 1)
  def axiParameter: A1AxiParameter = A1AxiParameter(addressBits, dataBits, idBits)
  def m1AxiParameter: A1AxiParameter = A1AxiParameter(m1AddressBits, m1DataBits, idBits)

class DitDahA3AxiMemArbiterLayers(p: DitDahA3AxiMemArbiterParameter) extends LayerInterface(p):
  def layers = Seq.empty

class DitDahA3AxiMemArbiterProbe(p: DitDahA3AxiMemArbiterParameter)
    extends DVBundle[DitDahA3AxiMemArbiterParameter, DitDahA3AxiMemArbiterLayers](p)

class DitDahA3AxiMemArbiterIO(p: DitDahA3AxiMemArbiterParameter) extends HWBundle(p):
  val clock = Flipped(new ClockBundle)
  val reset = Flipped(new ResetBundle)
  val m0    = Flipped(new A1AxiBundle(p.axiParameter))
  val m1    = Flipped(new A1AxiBundle(p.m1AxiParameter))
  val out   = Aligned(new A1AxiBundle(p.axiParameter))

@hwGenerator
object DitDahA3AxiMemArbiter
    extends Generator[
      DitDahA3AxiMemArbiterParameter,
      DitDahA3AxiMemArbiterLayers,
      DitDahA3AxiMemArbiterIO,
      DitDahA3AxiMemArbiterProbe
    ]:
  override def moduleName(p: DitDahA3AxiMemArbiterParameter): String =
    if p.m1DataBits == p.dataBits && p.m1AddressBits == p.addressBits then "DitDahA3AxiMemArbiter"
    else s"DitDahA3AxiMemArbiter_m1a${p.m1AddressBits}_d${p.m1DataBits}"

  def architecture(p: DitDahA3AxiMemArbiterParameter) =
    val io = summon[Interface[DitDahA3AxiMemArbiterIO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    def extM1Addr(a: Referable[UInt])(using Block): Referable[UInt] =
      if p.m1AddressBits == p.addressBits then a
      else (0.B(p.addressBits - p.m1AddressBits) ## a.asBits).asUInt

    def sizeStep4(sz: Referable[UInt])(using Block): Referable[UInt] =
      (sz === 0.U(3)).?(1.U(4), (sz === 1.U(3)).?(2.U(4), (sz === 2.U(3)).?(4.U(4), 8.U(4))))

    // Write arbiter FSM: 0=IDLE, 1=AW, 2=W, 3=B
    val wState = RegInit(0.U(2))
    val wOwner = RegInit(false.B)
    val wRr = RegInit(false.B)
    val wAddr = Reg(new A1AxiAddress(p.axiParameter))
    val wM1Off = RegInit(0.U(4))

    val wPickM1 = wRr.?(io.m1.aw.valid, !io.m0.aw.valid & io.m1.aw.valid)
    val wPickM0 = !wPickM1 & io.m0.aw.valid
    io.m0.aw.ready := (wState === 0.U(2)) & wPickM0
    io.m1.aw.ready := (wState === 0.U(2)) & wPickM1

    io.out.aw.valid := wState === 1.U(2)
    io.out.aw.bits  :<= wAddr

    val m1WData: Referable[UInt] =
      if p.m1DataBits == p.dataBits then io.m1.w.bits.data
      else
        val hi = wM1Off.asBits.bit(3)
        hi.?(io.m1.w.bits.data.asBits ## 0.B(64), 0.B(64) ## io.m1.w.bits.data.asBits).asUInt
    val m1WStrb: Referable[UInt] =
      if p.m1DataBits == p.dataBits then io.m1.w.bits.strb
      else
        val hi = wM1Off.asBits.bit(3)
        hi.?(io.m1.w.bits.strb.asBits ## 0.B(8), 0.B(8) ## io.m1.w.bits.strb.asBits).asUInt

    io.out.w.valid := (wState === 2.U(2)) & wOwner.?(io.m1.w.valid, io.m0.w.valid)
    io.out.w.bits.data := wOwner.?(m1WData, io.m0.w.bits.data)
    io.out.w.bits.strb := wOwner.?(m1WStrb, io.m0.w.bits.strb)
    io.out.w.bits.last := wOwner.?(io.m1.w.bits.last, io.m0.w.bits.last)
    io.m0.w.ready := (wState === 2.U(2)) & !wOwner & io.out.w.ready
    io.m1.w.ready := (wState === 2.U(2)) & wOwner & io.out.w.ready

    io.m0.b.valid := (wState === 3.U(2)) & !wOwner & io.out.b.valid
    io.m0.b.bits  :<= io.out.b.bits
    io.m1.b.valid := (wState === 3.U(2)) & wOwner & io.out.b.valid
    io.m1.b.bits  :<= io.out.b.bits
    io.out.b.ready := (wState === 3.U(2)) & wOwner.?(io.m1.b.ready, io.m0.b.ready)

    when(wState === 0.U(2)) {
      when(wPickM0) {
        wOwner := false.B
        wRr    := true.B
        wAddr  :<= io.m0.aw.bits
        wState := 1.U(2)
      }.otherwise {
        when(wPickM1) {
          wOwner      := true.B
          wRr         := false.B
          wAddr.id    := io.m1.aw.bits.id
          wAddr.addr  := extM1Addr(io.m1.aw.bits.addr)
          wAddr.len   := io.m1.aw.bits.len
          wAddr.size  := io.m1.aw.bits.size
          wAddr.burst := io.m1.aw.bits.burst
          wAddr.lock  := io.m1.aw.bits.lock
          wAddr.cache := io.m1.aw.bits.cache
          wAddr.prot  := io.m1.aw.bits.prot
          wAddr.qos   := io.m1.aw.bits.qos
          for sr <- io.m1.aw.bits.region; dr <- wAddr.region do dr := sr
          wM1Off      := io.m1.aw.bits.addr.asBits.bits(3, 0).asUInt
          wState      := 1.U(2)
        }
      }
    }.otherwise {
      when(wState === 1.U(2)) {
        when(io.out.aw.ready) { wState := 2.U(2) }
      }.otherwise {
        when(wState === 2.U(2)) {
          when(io.out.w.valid & io.out.w.ready) {
            when(wOwner) { wM1Off := (wM1Off + sizeStep4(wAddr.size)).asBits.bits(3, 0).asUInt }
            when(io.out.w.bits.last) { wState := 3.U(2) }
          }
        }.otherwise {
          when(io.out.b.valid & io.out.b.ready) { wState := 0.U(2) }
        }
      }
    }

    // Read arbiter FSM: 0=IDLE, 1=AR, 2=R
    val rState = RegInit(0.U(2))
    val rOwner = RegInit(false.B)
    val rRr = RegInit(false.B)
    val rAddr = Reg(new A1AxiAddress(p.axiParameter))
    val rM1Off = RegInit(0.U(4))

    val rPickM1 = rRr.?(io.m1.ar.valid, !io.m0.ar.valid & io.m1.ar.valid)
    val rPickM0 = !rPickM1 & io.m0.ar.valid
    io.m0.ar.ready := (rState === 0.U(2)) & rPickM0
    io.m1.ar.ready := (rState === 0.U(2)) & rPickM1

    io.out.ar.valid := rState === 1.U(2)
    io.out.ar.bits  :<= rAddr

    io.m0.r.valid := (rState === 2.U(2)) & !rOwner & io.out.r.valid
    io.m0.r.bits  :<= io.out.r.bits
    io.m1.r.valid     := (rState === 2.U(2)) & rOwner & io.out.r.valid
    io.m1.r.bits.id   := io.out.r.bits.id
    io.m1.r.bits.resp := io.out.r.bits.resp
    io.m1.r.bits.last := io.out.r.bits.last
    io.m1.r.bits.data := {
      if p.m1DataBits == p.dataBits then io.out.r.bits.data
      else
        val hi = rM1Off.asBits.bit(3)
        hi.?(io.out.r.bits.data.asBits.bits(127, 64), io.out.r.bits.data.asBits.bits(63, 0)).asUInt
    }
    io.out.r.ready := (rState === 2.U(2)) & rOwner.?(io.m1.r.ready, io.m0.r.ready)

    when(rState === 0.U(2)) {
      when(rPickM0) {
        rOwner := false.B
        rRr    := true.B
        rAddr  :<= io.m0.ar.bits
        rState := 1.U(2)
      }.otherwise {
        when(rPickM1) {
          rOwner      := true.B
          rRr         := false.B
          rAddr.id    := io.m1.ar.bits.id
          rAddr.addr  := extM1Addr(io.m1.ar.bits.addr)
          rAddr.len   := io.m1.ar.bits.len
          rAddr.size  := io.m1.ar.bits.size
          rAddr.burst := io.m1.ar.bits.burst
          rAddr.lock  := io.m1.ar.bits.lock
          rAddr.cache := io.m1.ar.bits.cache
          rAddr.prot  := io.m1.ar.bits.prot
          rAddr.qos   := io.m1.ar.bits.qos
          for sr <- io.m1.ar.bits.region; dr <- rAddr.region do dr := sr
          rM1Off      := io.m1.ar.bits.addr.asBits.bits(3, 0).asUInt
          rState      := 1.U(2)
        }
      }
    }.otherwise {
      when(rState === 1.U(2)) {
        when(io.out.ar.ready) { rState := 2.U(2) }
      }.otherwise {
        when(io.out.r.valid & io.out.r.ready) {
          when(rOwner) { rM1Off := (rM1Off + sizeStep4(rAddr.size)).asBits.bits(3, 0).asUInt }
          when(io.out.r.bits.last) { rState := 0.U(2) }
        }
      }
    }

// ---------------------------------------------------------------------------
// 2b. DitDahA3SocAxi4Router: 128-bit CPU/mem -> 64-bit MMIO peripheral router
// ---------------------------------------------------------------------------

case class DitDahA3SocAxi4RouterParameter(
  addressBits: Int = 48,
  dataBits: Int = 128,
  idBits: Int = 2,
  periphAddressBits: Int = 34,
  periphDataBits: Int = 64,
  uartRegion: AddressRange = AddressRange("uart3", BigInt("10000000", 16), BigInt("1000", 16)),
  plicRegion: AddressRange = AddressRange("plic", BigInt("0c000000", 16), BigInt("04000000", 16)),
  stressRegion: Option[AddressRange] = Some(AddressRange("stress_gen", BigInt("10010000", 16), BigInt("1000", 16))),
  ubridgeRegion: Option[AddressRange] = Some(AddressRange("uart_bridge", BigInt("10020000", 16), BigInt("1000", 16))),
  memRegions: Vector[AddressRange] = Vector(
    AddressRange("bootrom", BigInt("00010000", 16), BigInt("00010000", 16)),
    AddressRange("ram", BigInt("80000000", 16), BigInt("00400000", 16))
  )
) extends Parameter derives ReadWriter:
  require(addressBits >= 32 && addressBits <= 56)
  require(periphAddressBits >= 32 && periphAddressBits <= addressBits)
  require(dataBits == 128 && periphDataBits == 64)
  require(idBits >= 1)
  def cpuAxiParameter: A1AxiParameter = A1AxiParameter(addressBits, dataBits, idBits)
  def periphAxiParameter: A1AxiParameter = A1AxiParameter(periphAddressBits, periphDataBits, idBits)

class DitDahA3SocAxi4RouterLayers(p: DitDahA3SocAxi4RouterParameter) extends LayerInterface(p):
  def layers = Seq.empty

class DitDahA3SocAxi4RouterProbe(p: DitDahA3SocAxi4RouterParameter)
    extends DVBundle[DitDahA3SocAxi4RouterParameter, DitDahA3SocAxi4RouterLayers](p)

class DitDahA3SocAxi4RouterIO(p: DitDahA3SocAxi4RouterParameter) extends HWBundle(p):
  val clock   = Flipped(new ClockBundle)
  val reset   = Flipped(new ResetBundle)
  val cpu     = Flipped(new A1AxiBundle(p.cpuAxiParameter))
  val mem     = Aligned(new A1AxiBundle(p.cpuAxiParameter))
  val uart    = Aligned(new A1AxiBundle(p.periphAxiParameter))
  val plic    = Aligned(new A1AxiBundle(p.periphAxiParameter))
  val stress  = Option.when(p.stressRegion.nonEmpty)(Aligned(new A1AxiBundle(p.periphAxiParameter)))
  val ubridge = Option.when(p.ubridgeRegion.nonEmpty)(Aligned(new A1AxiBundle(p.periphAxiParameter)))

@hwGenerator
object DitDahA3SocAxi4Router
    extends Generator[
      DitDahA3SocAxi4RouterParameter,
      DitDahA3SocAxi4RouterLayers,
      DitDahA3SocAxi4RouterIO,
      DitDahA3SocAxi4RouterProbe
    ]:
  override def moduleName(p: DitDahA3SocAxi4RouterParameter): String = "DitDahA3SocAxi4Router"

  def architecture(p: DitDahA3SocAxi4RouterParameter) =
    val io = summon[Interface[DitDahA3SocAxi4RouterIO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val addrW = p.addressBits
    val pAddrW = p.periphAddressBits
    val idW = p.idBits
    val errIdx = 7

    def inRange(addr: Referable[UInt], r: AddressRange)(using Block): Referable[Bool] =
      (addr >= r.base.U(addrW)) & (addr <= (r.end - 1).U(addrW))

    def decodeTarget(addr: Referable[UInt])(using Block): Wire[UInt] =
      val t = Wire(UInt(3)); t := errIdx.U(3)
      val hitMem = p.memRegions.foldLeft[Referable[Bool]](false.B)((acc, r) => acc | inRange(addr, r))
      when(hitMem) { t := 0.U(3) }
      when(inRange(addr, p.uartRegion)) { t := 1.U(3) }
      when(inRange(addr, p.plicRegion)) { t := 2.U(3) }
      p.stressRegion.foreach(r => when(inRange(addr, r)) { t := 3.U(3) })
      p.ubridgeRegion.foreach(r => when(inRange(addr, r)) { t := 4.U(3) })
      t

    val periphSlaves: Seq[(Int, Referable[A1AxiBundle])] =
      Seq((1, io.uart), (2, io.plic)) ++
        io.stress.map(s => (3, s)).toSeq ++
        io.ubridge.map(u => (4, u)).toSeq

    // Write FSM: 0=IDLE, 1=AW, 2=W, 3=B
    val wState = RegInit(0.U(2))
    val wTarget = RegInit(errIdx.U(3))
    val wAddr = Reg(new A1AxiAddress(p.cpuAxiParameter))

    io.cpu.aw.ready := wState === 0.U(2)
    val wSelMem = wTarget === 0.U(3)
    io.mem.aw.valid := (wState === 1.U(2)) & wSelMem
    io.mem.aw.bits  :<= wAddr
    io.mem.w.valid  := (wState === 2.U(2)) & wSelMem & io.cpu.w.valid
    io.mem.w.bits   :<= io.cpu.w.bits
    io.mem.b.ready  := (wState === 3.U(2)) & wSelMem & io.cpu.b.ready

    val wHi = wAddr.addr.asBits.bit(3)
    val pWData = wHi.?(io.cpu.w.bits.data.asBits.bits(127, 64), io.cpu.w.bits.data.asBits.bits(63, 0)).asUInt
    val pWStrb = wHi.?(io.cpu.w.bits.strb.asBits.bits(15, 8), io.cpu.w.bits.strb.asBits.bits(7, 0)).asUInt
    val pWAddr = wAddr.addr.asBits.bits(pAddrW - 1, 0).asUInt
    val pWSize = (wAddr.size > 3.U(3)).?(3.U(3), wAddr.size)

    for (idx, s) <- periphSlaves do
      val sel = wTarget === idx.U(3)
      s.aw.valid      := (wState === 1.U(2)) & sel
      s.aw.bits.id    := wAddr.id
      s.aw.bits.addr  := pWAddr
      s.aw.bits.len   := wAddr.len
      s.aw.bits.size  := pWSize
      s.aw.bits.burst := wAddr.burst
      s.aw.bits.lock  := wAddr.lock
      s.aw.bits.cache := wAddr.cache
      s.aw.bits.prot  := wAddr.prot
      s.aw.bits.qos   := wAddr.qos
      for sr <- wAddr.region; dr <- s.aw.bits.region do dr := sr
      s.w.valid       := (wState === 2.U(2)) & sel & io.cpu.w.valid
      s.w.bits.data   := pWData
      s.w.bits.strb   := pWStrb
      s.w.bits.last   := io.cpu.w.bits.last
      s.b.ready       := (wState === 3.U(2)) & sel & io.cpu.b.ready

    val selAwReady = Wire(Bool()); selAwReady := true.B
    val selWReady = Wire(Bool()); selWReady := true.B
    val selBValid = Wire(Bool()); selBValid := true.B
    val selBId = Wire(UInt(idW)); selBId := wAddr.id
    val selBResp = Wire(UInt(2)); selBResp := 3.U(2)
    when(wSelMem) {
      selAwReady := io.mem.aw.ready
      selWReady  := io.mem.w.ready
      selBValid  := io.mem.b.valid
      selBId     := io.mem.b.bits.id
      selBResp   := io.mem.b.bits.resp
    }
    for (idx, s) <- periphSlaves do
      when(wTarget === idx.U(3)) {
        selAwReady := s.aw.ready
        selWReady  := s.w.ready
        selBValid  := s.b.valid
        selBId     := s.b.bits.id
        selBResp   := s.b.bits.resp
      }

    io.cpu.w.ready     := (wState === 2.U(2)) & selWReady
    io.cpu.b.valid     := (wState === 3.U(2)) & selBValid
    io.cpu.b.bits.id   := selBId
    io.cpu.b.bits.resp := selBResp

    when(wState === 0.U(2)) {
      when(io.cpu.aw.valid) {
        val tgt = decodeTarget(io.cpu.aw.bits.addr)
        wAddr   :<= io.cpu.aw.bits
        wTarget := tgt
        wState  := (tgt === errIdx.U(3)).?(2.U(2), 1.U(2))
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

    // Read FSM: 0=IDLE, 1=AR, 2=R
    val rState = RegInit(0.U(2))
    val rTarget = RegInit(errIdx.U(3))
    val rAddr = Reg(new A1AxiAddress(p.cpuAxiParameter))
    val rErrRem = RegInit(0.U(8))

    io.cpu.ar.ready := rState === 0.U(2)
    val rSelMem = rTarget === 0.U(3)
    io.mem.ar.valid := (rState === 1.U(2)) & rSelMem
    io.mem.ar.bits  :<= rAddr
    io.mem.r.ready  := (rState === 2.U(2)) & rSelMem & io.cpu.r.ready

    val pRAddr = rAddr.addr.asBits.bits(pAddrW - 1, 0).asUInt
    val pRSize = (rAddr.size > 3.U(3)).?(3.U(3), rAddr.size)

    for (idx, s) <- periphSlaves do
      val sel = rTarget === idx.U(3)
      s.ar.valid      := (rState === 1.U(2)) & sel
      s.ar.bits.id    := rAddr.id
      s.ar.bits.addr  := pRAddr
      s.ar.bits.len   := rAddr.len
      s.ar.bits.size  := pRSize
      s.ar.bits.burst := rAddr.burst
      s.ar.bits.lock  := rAddr.lock
      s.ar.bits.cache := rAddr.cache
      s.ar.bits.prot  := rAddr.prot
      s.ar.bits.qos   := rAddr.qos
      for sr <- rAddr.region; dr <- s.ar.bits.region do dr := sr
      s.r.ready       := (rState === 2.U(2)) & sel & io.cpu.r.ready

    val selArReady = Wire(Bool()); selArReady := true.B
    val selRValid = Wire(Bool()); selRValid := true.B
    val selRId = Wire(UInt(idW)); selRId := rAddr.id
    val selRData = Wire(UInt(128)); selRData := 0.U(128)
    val selRResp = Wire(UInt(2)); selRResp := 3.U(2)
    val selRLast = Wire(Bool()); selRLast := rErrRem === 0.U(8)
    when(rSelMem) {
      selArReady := io.mem.ar.ready
      selRValid  := io.mem.r.valid
      selRId     := io.mem.r.bits.id
      selRData   := io.mem.r.bits.data
      selRResp   := io.mem.r.bits.resp
      selRLast   := io.mem.r.bits.last
    }
    for (idx, s) <- periphSlaves do
      when(rTarget === idx.U(3)) {
        selArReady := s.ar.ready
        selRValid  := s.r.valid
        selRId     := s.r.bits.id
        selRData   := (s.r.bits.data.asBits ## s.r.bits.data.asBits).asUInt
        selRResp   := s.r.bits.resp
        selRLast   := s.r.bits.last
      }

    io.cpu.r.valid     := (rState === 2.U(2)) & selRValid
    io.cpu.r.bits.id   := selRId
    io.cpu.r.bits.data := selRData
    io.cpu.r.bits.resp := selRResp
    io.cpu.r.bits.last := selRLast

    when(rState === 0.U(2)) {
      when(io.cpu.ar.valid) {
        val tgt = decodeTarget(io.cpu.ar.bits.addr)
        rAddr   :<= io.cpu.ar.bits
        rTarget := tgt
        rErrRem := io.cpu.ar.bits.len
        rState  := (tgt === errIdx.U(3)).?(2.U(2), 1.U(2))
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
              rErrRem := (rErrRem - 1.U(8)).asBits.bits(7, 0).asUInt
            }
          }
        }
      }
    }

// ---------------------------------------------------------------------------
// 3. DitDahA3ClusterCore: Wraps multi-core DitDahA3Cluster (CHI-E + L2 + L3)
// ---------------------------------------------------------------------------

case class DitDahA3ClusterCoreParameter(
  cpu: DitDahA3Parameter,
  stressIrqCount: Int = 4
) extends Parameter derives ReadWriter:
  require(cpu.chiInterconnect, "DitDahA3ClusterCore requires chiInterconnect == true")
  def axi5Parameter: A1Axi5Parameter = A1Axi5Parameter(
    addressBits = cpu.physicalAddressBits,
    dataBits = cpu.axiDataBits,
    idBits = cpu.axi5Parameter.idBits,
    regionBits = cpu.axi5Parameter.regionBits,
    userBits = cpu.axi5Parameter.userBits,
    atomicTransactions = cpu.externalAxi5,
    wakeup = cpu.externalAxi5,
    poison = false
  )
  def axi4Parameter: A1AxiParameter = axi5Parameter.toAxi4Parameter

class DitDahA3ClusterCoreLayers(p: DitDahA3ClusterCoreParameter) extends LayerInterface(p):
  def layers = Seq.empty

class DitDahA3ClusterCoreProbe(p: DitDahA3ClusterCoreParameter)
    extends DVBundle[DitDahA3ClusterCoreParameter, DitDahA3ClusterCoreLayers](p)

class DitDahA3ClusterCoreIO(p: DitDahA3ClusterCoreParameter) extends HWBundle(p):
  val clock     = Flipped(new ClockBundle)
  val reset     = Flipped(new ResetBundle)
  val axi       = Option.when(!p.cpu.externalAxi5)(Aligned(new A1AxiBundle(p.axi4Parameter)))
  val axi5      = Option.when(p.cpu.externalAxi5)(Aligned(new A1Axi5Bundle(p.axi5Parameter)))
  val dmaAxi    = Option.when(p.cpu.enableCoherentDma)(Flipped(new A1AxiBundle(p.axi4Parameter)))
  val uartIrq   = Option.when(p.cpu.enablePlic)(Flipped(new IrqLinesBundle(1)))
  val stressIrq = Option.when(p.cpu.enablePlic && p.stressIrqCount > 0)(Flipped(new IrqLinesBundle(p.stressIrqCount)))
  val jtag      = Option.when(p.cpu.enableDebug)(Flipped(new JtagBundle))
  val status    = Aligned(new DitDahA3SocStatusBundle)

@hwGenerator
object DitDahA3ClusterCore
    extends Generator[
      DitDahA3ClusterCoreParameter,
      DitDahA3ClusterCoreLayers,
      DitDahA3ClusterCoreIO,
      DitDahA3ClusterCoreProbe
    ]:
  override def moduleName(p: DitDahA3ClusterCoreParameter): String = "DitDahA3ClusterCore"

  def architecture(p: DitDahA3ClusterCoreParameter) =
    val io = summon[Interface[DitDahA3ClusterCoreIO]]
    val clusterParam = p.cpu.copy(enableTrace = false, enableFormalLayers = false)
    val cluster = DitDahA3Cluster.instantiate(clusterParam)
    val harts = clusterParam.hartCount

    cluster.io.clock        := io.clock.clock
    cluster.io.reset        := io.reset.reset
    cluster.io.irqExternalM := 0.U(harts)
    cluster.io.irqExternalS := 0.U(harts)
    cluster.io.alwaysOnClock.foreach(_ := io.clock.clock)
    cluster.io.resetVectorStrap.foreach(_ := clusterParam.resetVector.U(64))
    cluster.io.perHartReset.foreach(_ := 0.U(harts))
    cluster.io.rnmi.foreach(_ := 0.U(harts))
    cluster.io.qChannel.foreach { q =>
      q.qreqn       := true.B
      q.l2FlushDone := true.B
    }
    cluster.io.dft.foreach { d =>
      d.dftScanEnable  := false.B
      d.dftClockBypass := false.B
      d.dftResetBypass := false.B
      d.dftMbistMode   := false.B
    }
    cluster.io.eccInject.foreach { inj =>
      inj.valid    := false.B
      inj.data     := 0.U(64)
      inj.flipMask := 0.U(72)
      inj.addr     := 0.U(64)
      inj.sourceId := 0.U(8)
    }

    cluster.io.plicSourceIrq.foreach { dst =>
      val uBit = io.uartIrq.map(_.lines.asBits).getOrElse(0.B(1))
      val lowBits: Referable[Bits] = io.stressIrq match
        case Some(s) => s.lines.asBits ## uBit
        case None    => uBit
      val used = 1 + (if io.stressIrq.isDefined then p.stressIrqCount else 0)
      val packed = if clusterParam.plicSources == used then lowBits else (0.B(clusterParam.plicSources - used) ## lowBits)
      dst := packed.asUInt
    }
    cluster.io.plicEdgeTriggered.foreach(_ := 0.U(clusterParam.plicSources))

    for jIn <- io.jtag; jDst <- cluster.io.jtag do
      jDst.tck      := jIn.tck
      jDst.trstN    := jIn.trstN
      jDst.tms      := jIn.tms
      jDst.tdi      := jIn.tdi
      jIn.tdo       := jDst.tdo
      jIn.tdoEnable := jDst.tdoEnable

    for src <- cluster.io.axi; dst <- io.axi do
      dst.aw.valid      := src.aw.valid
      dst.aw.bits.id    := src.aw.bits.id
      dst.aw.bits.addr  := src.aw.bits.addr
      dst.aw.bits.len   := src.aw.bits.len
      dst.aw.bits.size  := src.aw.bits.size
      dst.aw.bits.burst := src.aw.bits.burst
      dst.aw.bits.lock  := src.aw.bits.lock
      dst.aw.bits.cache := src.aw.bits.cache
      dst.aw.bits.prot  := src.aw.bits.prot
      dst.aw.bits.qos   := src.aw.bits.qos
      for sr <- src.aw.bits.region; dr <- dst.aw.bits.region do dr := sr
      src.aw.ready      := dst.aw.ready

      dst.w.valid     := src.w.valid
      dst.w.bits.data := src.w.bits.data
      dst.w.bits.strb := src.w.bits.strb
      dst.w.bits.last := src.w.bits.last
      src.w.ready     := dst.w.ready

      src.b.valid     := dst.b.valid
      src.b.bits.id   := dst.b.bits.id
      src.b.bits.resp := dst.b.bits.resp
      dst.b.ready     := src.b.ready

      dst.ar.valid      := src.ar.valid
      dst.ar.bits.id    := src.ar.bits.id
      dst.ar.bits.addr  := src.ar.bits.addr
      dst.ar.bits.len   := src.ar.bits.len
      dst.ar.bits.size  := src.ar.bits.size
      dst.ar.bits.burst := src.ar.bits.burst
      dst.ar.bits.lock  := src.ar.bits.lock
      dst.ar.bits.cache := src.ar.bits.cache
      dst.ar.bits.prot  := src.ar.bits.prot
      dst.ar.bits.qos   := src.ar.bits.qos
      for sr <- src.ar.bits.region; dr <- dst.ar.bits.region do dr := sr
      src.ar.ready      := dst.ar.ready

      src.r.valid     := dst.r.valid
      src.r.bits.id   := dst.r.bits.id
      src.r.bits.data := dst.r.bits.data
      src.r.bits.resp := dst.r.bits.resp
      src.r.bits.last := dst.r.bits.last
      dst.r.ready     := src.r.ready

    for src <- cluster.io.axi5; dst <- io.axi5 do
      dst.aw.valid      := src.aw.valid
      dst.aw.bits.id    := src.aw.bits.id
      dst.aw.bits.addr  := src.aw.bits.addr
      dst.aw.bits.len   := src.aw.bits.len
      dst.aw.bits.size  := src.aw.bits.size
      dst.aw.bits.burst := src.aw.bits.burst
      dst.aw.bits.lock  := src.aw.bits.lock
      dst.aw.bits.cache := src.aw.bits.cache
      dst.aw.bits.prot  := src.aw.bits.prot
      dst.aw.bits.qos   := src.aw.bits.qos
      for sr <- src.aw.bits.region; dr <- dst.aw.bits.region do dr := sr
      for sa <- src.aw.bits.atop; da <- dst.aw.bits.atop do da := sa
      src.aw.ready      := dst.aw.ready

      dst.w.valid     := src.w.valid
      dst.w.bits.data := src.w.bits.data
      dst.w.bits.strb := src.w.bits.strb
      dst.w.bits.last := src.w.bits.last
      src.w.ready     := dst.w.ready

      src.b.valid     := dst.b.valid
      src.b.bits.id   := dst.b.bits.id
      src.b.bits.resp := dst.b.bits.resp
      dst.b.ready     := src.b.ready

      dst.ar.valid      := src.ar.valid
      dst.ar.bits.id    := src.ar.bits.id
      dst.ar.bits.addr  := src.ar.bits.addr
      dst.ar.bits.len   := src.ar.bits.len
      dst.ar.bits.size  := src.ar.bits.size
      dst.ar.bits.burst := src.ar.bits.burst
      dst.ar.bits.lock  := src.ar.bits.lock
      dst.ar.bits.cache := src.ar.bits.cache
      dst.ar.bits.prot  := src.ar.bits.prot
      dst.ar.bits.qos   := src.ar.bits.qos
      for sr <- src.ar.bits.region; dr <- dst.ar.bits.region do dr := sr
      src.ar.ready      := dst.ar.ready

      src.r.valid     := dst.r.valid
      src.r.bits.id   := dst.r.bits.id
      src.r.bits.data := dst.r.bits.data
      src.r.bits.resp := dst.r.bits.resp
      src.r.bits.last := dst.r.bits.last
      dst.r.ready     := src.r.ready

      for sw <- src.awakeup; dw <- dst.awakeup do dw := sw

    for src <- io.dmaAxi; dst <- cluster.io.dmaAxi do
      dst.aw.valid      := src.aw.valid
      dst.aw.bits.id    := src.aw.bits.id
      dst.aw.bits.addr  := src.aw.bits.addr
      dst.aw.bits.len   := src.aw.bits.len
      dst.aw.bits.size  := src.aw.bits.size
      dst.aw.bits.burst := src.aw.bits.burst
      dst.aw.bits.lock  := src.aw.bits.lock
      dst.aw.bits.cache := src.aw.bits.cache
      dst.aw.bits.prot  := src.aw.bits.prot
      dst.aw.bits.qos   := src.aw.bits.qos
      for sr <- src.aw.bits.region; dr <- dst.aw.bits.region do dr := sr
      src.aw.ready      := dst.aw.ready

      dst.w.valid     := src.w.valid
      dst.w.bits.data := src.w.bits.data
      dst.w.bits.strb := src.w.bits.strb
      dst.w.bits.last := src.w.bits.last
      src.w.ready     := dst.w.ready

      src.b.valid     := dst.b.valid
      src.b.bits.id   := dst.b.bits.id
      src.b.bits.resp := dst.b.bits.resp
      dst.b.ready     := src.b.ready

      dst.ar.valid      := src.ar.valid
      dst.ar.bits.id    := src.ar.bits.id
      dst.ar.bits.addr  := src.ar.bits.addr
      dst.ar.bits.len   := src.ar.bits.len
      dst.ar.bits.size  := src.ar.bits.size
      dst.ar.bits.burst := src.ar.bits.burst
      dst.ar.bits.lock  := src.ar.bits.lock
      dst.ar.bits.cache := src.ar.bits.cache
      dst.ar.bits.prot  := src.ar.bits.prot
      dst.ar.bits.qos   := src.ar.bits.qos
      for sr <- src.ar.bits.region; dr <- dst.ar.bits.region do dr := sr
      src.ar.ready      := dst.ar.ready

      src.r.valid     := dst.r.valid
      src.r.bits.id   := dst.r.bits.id
      src.r.bits.data := dst.r.bits.data
      src.r.bits.resp := dst.r.bits.resp
      src.r.bits.last := dst.r.bits.last
      dst.r.ready     := src.r.ready

    io.status.trap  := cluster.io.hartTrapped =/= 0.U(harts)
    io.status.busy  := (cluster.io.hartBusy =/= 0.U(harts)) | !cluster.io.fabricIdle
    io.status.sleep := cluster.io.coreSleeping.map(_ === ((BigInt(1) << harts) - 1).U(harts)).getOrElse(false.B)

// ---------------------------------------------------------------------------
// 4. DitDahA3SocAxi5Router: 1-to-3 AXI5/AXI4 router (mem AXI5, uart/stress AXI4)
// ---------------------------------------------------------------------------

case class DitDahA3SocAxi5RouterParameter(
  addressBits: Int = 48,
  dataBits: Int = 128,
  idBits: Int = 4,
  atomicTransactions: Boolean = true,
  wakeup: Boolean = true,
  uartRegion: AddressRange = AddressRange("uart0", BigInt("10000000", 16), BigInt("1000", 16)),
  stressRegion: Option[AddressRange] = Some(AddressRange("stress_gen", BigInt("10010000", 16), BigInt("1000", 16))),
  memRegions: Vector[AddressRange] = Vector(
    AddressRange("bootrom", BigInt("00010000", 16), BigInt("00010000", 16)),
    AddressRange("ram", BigInt("80000000", 16), BigInt("04000000", 16))
  )
) extends Parameter derives ReadWriter:
  require(addressBits >= 32 && addressBits <= 56)
  require(Set(64, 128, 256, 512).contains(dataBits))
  require(idBits >= 1)
  def axi5Parameter: A1Axi5Parameter = A1Axi5Parameter(
    addressBits = addressBits,
    dataBits = dataBits,
    idBits = idBits,
    atomicTransactions = atomicTransactions,
    wakeup = wakeup,
    poison = false
  )
  def axi4Parameter: A1AxiParameter = axi5Parameter.toAxi4Parameter

class DitDahA3SocAxi5RouterLayers(p: DitDahA3SocAxi5RouterParameter) extends LayerInterface(p):
  def layers = Seq.empty

class DitDahA3SocAxi5RouterProbe(p: DitDahA3SocAxi5RouterParameter)
    extends DVBundle[DitDahA3SocAxi5RouterParameter, DitDahA3SocAxi5RouterLayers](p)

class DitDahA3SocAxi5RouterIO(p: DitDahA3SocAxi5RouterParameter) extends HWBundle(p):
  val clock  = Flipped(new ClockBundle)
  val reset  = Flipped(new ResetBundle)
  val cpu    = Flipped(new A1Axi5Bundle(p.axi5Parameter))
  val mem    = Aligned(new A1Axi5Bundle(p.axi5Parameter))
  val uart   = Aligned(new A1AxiBundle(p.axi4Parameter))
  val stress = Option.when(p.stressRegion.nonEmpty)(Aligned(new A1AxiBundle(p.axi4Parameter)))

@hwGenerator
object DitDahA3SocAxi5Router
    extends Generator[
      DitDahA3SocAxi5RouterParameter,
      DitDahA3SocAxi5RouterLayers,
      DitDahA3SocAxi5RouterIO,
      DitDahA3SocAxi5RouterProbe
    ]:
  override def moduleName(p: DitDahA3SocAxi5RouterParameter): String = "DitDahA3SocAxi5Router"

  def architecture(p: DitDahA3SocAxi5RouterParameter) =
    val io = summon[Interface[DitDahA3SocAxi5RouterIO]]
    given ClockScope = ClockScope.posedge(io.clock.clock)
    given ResetScope = ResetScope.syncActiveHigh(io.reset.reset)

    val addrW = p.addressBits
    val idW = p.idBits
    val dataW = p.dataBits
    val errIdx = 3

    def inRange(addr: Referable[UInt], r: AddressRange)(using Block): Referable[Bool] =
      (addr >= r.base.U(addrW)) & (addr <= (r.end - 1).U(addrW))

    def decodeTarget(addr: Referable[UInt])(using Block): Wire[UInt] =
      val t = Wire(UInt(2)); t := errIdx.U(2)
      val hitMem = p.memRegions.foldLeft[Referable[Bool]](false.B)((acc, r) => acc | inRange(addr, r))
      when(hitMem) { t := 0.U(2) }
      when(inRange(addr, p.uartRegion)) { t := 1.U(2) }
      p.stressRegion.foreach(r => when(inRange(addr, r)) { t := 2.U(2) })
      t

    val axi4Slaves: Seq[(Int, Referable[A1AxiBundle])] =
      Seq((1, io.uart)) ++ io.stress.map(s => (2, s)).toSeq

    // Write channel FSM
    val wState = RegInit(0.U(2))
    val wTarget = RegInit(errIdx.U(2))
    val wAddr = Reg(new A1Axi5WriteAddress(p.axi5Parameter))

    io.cpu.aw.ready := wState === 0.U(2)

    val wSelMem = wTarget === 0.U(2)
    io.mem.aw.valid := (wState === 1.U(2)) & wSelMem
    io.mem.aw.bits  :<= wAddr
    io.mem.w.valid  := (wState === 2.U(2)) & wSelMem & io.cpu.w.valid
    io.mem.w.bits   :<= io.cpu.w.bits
    io.mem.b.ready  := (wState === 3.U(2)) & wSelMem & io.cpu.b.ready

    for (idx, s) <- axi4Slaves do
      val sel = wTarget === idx.U(2)
      s.aw.valid      := (wState === 1.U(2)) & sel
      s.aw.bits.id    := wAddr.id
      s.aw.bits.addr  := wAddr.addr
      s.aw.bits.len   := wAddr.len
      s.aw.bits.size  := wAddr.size
      s.aw.bits.burst := wAddr.burst
      s.aw.bits.lock  := wAddr.lock
      s.aw.bits.cache := wAddr.cache
      s.aw.bits.prot  := wAddr.prot
      s.aw.bits.qos   := wAddr.qos
      for sr <- wAddr.region; dr <- s.aw.bits.region do dr := sr
      s.w.valid       := (wState === 2.U(2)) & sel & io.cpu.w.valid
      s.w.bits.data   := io.cpu.w.bits.data
      s.w.bits.strb   := io.cpu.w.bits.strb
      s.w.bits.last   := io.cpu.w.bits.last
      s.b.ready       := (wState === 3.U(2)) & sel & io.cpu.b.ready

    val selAwReady = Wire(Bool()); selAwReady := true.B
    val selWReady = Wire(Bool()); selWReady := true.B
    val selBValid = Wire(Bool()); selBValid := true.B
    val selBId = Wire(UInt(idW)); selBId := wAddr.id
    val selBResp = Wire(UInt(2)); selBResp := 3.U(2)
    when(wSelMem) {
      selAwReady := io.mem.aw.ready
      selWReady  := io.mem.w.ready
      selBValid  := io.mem.b.valid
      selBId     := io.mem.b.bits.id
      selBResp   := io.mem.b.bits.resp
    }
    for (idx, s) <- axi4Slaves do
      when(wTarget === idx.U(2)) {
        selAwReady := s.aw.ready
        selWReady  := s.w.ready
        selBValid  := s.b.valid
        selBId     := s.b.bits.id
        selBResp   := s.b.bits.resp
      }

    io.cpu.w.ready     := (wState === 2.U(2)) & selWReady
    io.cpu.b.valid     := (wState === 3.U(2)) & selBValid
    io.cpu.b.bits.id   := selBId
    io.cpu.b.bits.resp := selBResp

    when(wState === 0.U(2)) {
      when(io.cpu.aw.valid) {
        val tgt = decodeTarget(io.cpu.aw.bits.addr)
        wAddr   :<= io.cpu.aw.bits
        wTarget := tgt
        wState  := (tgt === errIdx.U(2)).?(2.U(2), 1.U(2))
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

    // Read channel FSM
    val rState = RegInit(0.U(2))
    val rTarget = RegInit(errIdx.U(2))
    val rAddr = Reg(new A1AxiAddress(p.axi4Parameter))
    val rErrRem = RegInit(0.U(8))

    io.cpu.ar.ready := rState === 0.U(2)

    val rSelMem = rTarget === 0.U(2)
    io.mem.ar.valid := (rState === 1.U(2)) & rSelMem
    io.mem.ar.bits  :<= rAddr
    io.mem.r.ready  := (rState === 2.U(2)) & rSelMem & io.cpu.r.ready

    for (idx, s) <- axi4Slaves do
      val sel = rTarget === idx.U(2)
      s.ar.valid := (rState === 1.U(2)) & sel
      s.ar.bits  :<= rAddr
      s.r.ready  := (rState === 2.U(2)) & sel & io.cpu.r.ready

    val selArReady = Wire(Bool()); selArReady := true.B
    val selRValid = Wire(Bool()); selRValid := true.B
    val selRId = Wire(UInt(idW)); selRId := rAddr.id
    val selRData = Wire(UInt(dataW)); selRData := 0.U(dataW)
    val selRResp = Wire(UInt(2)); selRResp := 3.U(2)
    val selRLast = Wire(Bool()); selRLast := rErrRem === 0.U(8)
    when(rSelMem) {
      selArReady := io.mem.ar.ready
      selRValid  := io.mem.r.valid
      selRId     := io.mem.r.bits.id
      selRData   := io.mem.r.bits.data
      selRResp   := io.mem.r.bits.resp
      selRLast   := io.mem.r.bits.last
    }
    for (idx, s) <- axi4Slaves do
      when(rTarget === idx.U(2)) {
        selArReady := s.ar.ready
        selRValid  := s.r.valid
        selRId     := s.r.bits.id
        selRData   := s.r.bits.data
        selRResp   := s.r.bits.resp
        selRLast   := s.r.bits.last
      }

    io.cpu.r.valid     := (rState === 2.U(2)) & selRValid
    io.cpu.r.bits.id   := selRId
    io.cpu.r.bits.data := selRData
    io.cpu.r.bits.resp := selRResp
    io.cpu.r.bits.last := selRLast

    when(rState === 0.U(2)) {
      when(io.cpu.ar.valid) {
        val tgt = decodeTarget(io.cpu.ar.bits.addr)
        rAddr   :<= io.cpu.ar.bits
        rTarget := tgt
        rErrRem := io.cpu.ar.bits.len
        rState  := (tgt === errIdx.U(2)).?(2.U(2), 1.U(2))
      }
    }.otherwise {
      when(rState === 1.U(2)) {
        when(selArReady) { rState := 2.U(2) }
      }.otherwise {
        when(io.cpu.r.valid & io.cpu.r.ready) {
          when(selRLast) {
            rState := 0.U(2)
          }.otherwise {
            when(rTarget === errIdx.U(2)) {
              rErrRem := (rErrRem - 1.U(8)).asBits.bits(7, 0).asUInt
            }
          }
        }
      }
    }

    for dw <- io.mem.awakeup do
      val cpuWake = io.cpu.awakeup.getOrElse(false.B)
      dw := cpuWake | ((wState =/= 0.U(2)) & wSelMem) | ((rState =/= 0.U(2)) & rSelMem)

// ---------------------------------------------------------------------------
// 5. AppA3Subsystem: Native Syntheke A3 Application Subsystem
//    Supports both single-core DitDahA3 (128-bit AXI4) and multi-core
//    DitDahA3Cluster (CHI-E Crossbar/Ring + L2 + L3 + AXI5 + DMA + PLIC + ECC).
// ---------------------------------------------------------------------------

final case class AppA3Config(
  moduleName: String = "DitDahAppA3",
  cpu: DitDahA3Parameter,
  clockHz: Long = 40000000L,
  timebaseHz: Long = 1000000L,
  baudRate: Int = 115200,
  uartName: String = "uart3",
  memRegions: Vector[AddressRange] = Vector(
    AddressRange("bootrom", BigInt("00010000", 16), BigInt("00010000", 16)),
    AddressRange("ram", BigInt("80000000", 16), BigInt("00400000", 16))
  ),
  clintRegion: AddressRange = AddressRange("clint", BigInt("02000000", 16), BigInt("00010000", 16)),
  reriRegion: Option[AddressRange] = None,
  uartRegion: AddressRange = AddressRange("uart3", BigInt("10000000", 16), BigInt("1000", 16)),
  plicRegion: AddressRange = AddressRange("plic", BigInt("0c000000", 16), BigInt("04000000", 16)),
  stressRegion: Option[AddressRange] = Some(AddressRange("stress_gen", BigInt("10010000", 16), BigInt("1000", 16))),
  ubridgeRegion: Option[AddressRange] = Some(AddressRange("uart_bridge", BigInt("10020000", 16), BigInt("1000", 16))),
  stressIrqCount: Int = 4,
  jtagTckHz: Long = 5000000L,
  enableFormalLayers: Boolean = false
)

final case class AppA3Ports(
  clock: InwardBoundary[ClockProtocol.type],
  reset: InwardBoundary[ResetProtocol.type],
  mem: OutwardBoundary[Axi4Protocol.type],
  uart: OutwardBoundary[UartProtocol.type],
  status: OutwardBoundary[SocStatusProtocol.type]
)

final case class AppA3ClusterPorts(
  clock: InwardBoundary[ClockProtocol.type],
  reset: InwardBoundary[ResetProtocol.type],
  mem: OutwardBoundary[Axi5Protocol.type],
  uart0: OutwardBoundary[UartProtocol.type],
  jtag: Vector[InwardBoundary[JtagProtocol.type]],
  status: OutwardBoundary[SocStatusProtocol.type]
)

object AppA3Subsystem:
  val defaultBootRomBase: BigInt = BigInt("00010000", 16)
  val defaultBootRomSize: BigInt = BigInt("00010000", 16)
  val defaultClintBase: BigInt   = BigInt("02000000", 16)
  val defaultClintSize: BigInt   = BigInt("00010000", 16)
  val defaultReriBase: BigInt    = BigInt("02010000", 16)
  val defaultReriSize: BigInt    = BigInt("00001000", 16)
  val defaultPlicBase: BigInt    = BigInt("0c000000", 16)
  val defaultPlicSize: BigInt    = BigInt("04000000", 16)
  val defaultUartBase: BigInt    = BigInt("10000000", 16)
  val defaultStressBase: BigInt  = BigInt("10010000", 16)
  val defaultUbridgeBase: BigInt = BigInt("10020000", 16)
  val defaultRamBase: BigInt     = BigInt("80000000", 16)

  def socMemoryRegions(
    ramBytes: BigInt,
    enableReri: Boolean = false,
    enableStressGen: Boolean = true,
    enableUartBridge: Boolean = true
  ): Seq[A3MemoryRegion] =
    val base = Seq(
      A3MemoryRegion(defaultBootRomBase, defaultBootRomSize, readable = true, writable = false, executable = true, device = false, atomic = false, dataCacheable = false),
      A3MemoryRegion(defaultClintBase, defaultClintSize, readable = true, writable = true, executable = false, device = true, atomic = false, dataCacheable = false)
    )
    val reri = Option.when(enableReri)(
      A3MemoryRegion(defaultReriBase, defaultReriSize, readable = true, writable = true, executable = false, device = true, atomic = false, dataCacheable = false)
    )
    val mmio = Seq(
      A3MemoryRegion(defaultPlicBase, defaultPlicSize, readable = true, writable = true, executable = false, device = true, atomic = false, dataCacheable = false),
      A3MemoryRegion(defaultUartBase, BigInt("1000", 16), readable = true, writable = true, executable = false, device = true, atomic = false, dataCacheable = false)
    )
    val stress = Option.when(enableStressGen)(
      A3MemoryRegion(defaultStressBase, BigInt("1000", 16), readable = true, writable = true, executable = false, device = true, atomic = false, dataCacheable = false)
    )
    val ubridge = Option.when(enableUartBridge)(
      A3MemoryRegion(defaultUbridgeBase, BigInt("1000", 16), readable = true, writable = true, executable = false, device = true, atomic = false, dataCacheable = false)
    )
    val ram = Seq(
      A3MemoryRegion(defaultRamBase, ramBytes, readable = true, writable = true, executable = true, device = false, atomic = true, dataCacheable = true)
    )
    base ++ reri ++ mmio ++ stress ++ ubridge ++ ram

  def sim1hConfig(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    ramBytes: BigInt = BigInt("00400000", 16),
    uartName: String = "uart3",
    enableStressGen: Boolean = true,
    enableUartBridge: Boolean = true,
    enableFormalLayers: Boolean = false
  ): AppA3Config =
    val cpu = DitDahA3Parameter(
      resetVector = defaultRamBase,
      hartCount = 1,
      enableM = true,
      enableA = true,
      enableF = true,
      enableD = true,
      enableC = true,
      enableBitManip = true,
      enableZicond = true,
      enableZcb = true,
      enableZfa = true,
      enableZfhmin = true,
      enableVector = true,
      vectorVlen = 128,
      vectorDlen = 128,
      vectorMemBits = 128,
      vectorFmaPipes = 2,
      vectorPrfEntries = 64,
      enableZvfhmin = true,
      enableZvfh = true,
      enableZvfbfmin = true,
      enableZvbb = true,
      enableZvkt = true,
      enableSupervisor = true,
      enableHypervisor = true,
      physicalAddressBits = 48,
      virtualAddressBits = 48,
      axiDataBits = 128,
      l1IBytes = 32768,
      l1DBytes = 32768,
      enableL1DPrefetch = true,
      l2CacheBytes = 0,
      l3CacheBytes = 0,
      chiInterconnect = false,
      enableFormalLayers = enableFormalLayers,
      memoryRegions = socMemoryRegions(ramBytes, enableReri = false, enableStressGen = enableStressGen, enableUartBridge = enableUartBridge)
    )
    cpu.validateRtl()
    AppA3Config(
      moduleName = "DitDahSocSingleA3",
      cpu = cpu,
      clockHz = clockHz,
      baudRate = baudRate,
      uartName = uartName,
      memRegions = Vector(
        AddressRange("bootrom", defaultBootRomBase, defaultBootRomSize),
        AddressRange("ram", defaultRamBase, ramBytes)
      ),
      clintRegion = AddressRange("clint", defaultClintBase, defaultClintSize),
      reriRegion = None,
      uartRegion = AddressRange(uartName, defaultUartBase, BigInt("1000", 16)),
      plicRegion = AddressRange("plic", defaultPlicBase, defaultPlicSize),
      stressRegion = Option.when(enableStressGen)(AddressRange("stress_gen", defaultStressBase, BigInt("1000", 16))),
      ubridgeRegion = Option.when(enableUartBridge)(AddressRange("uart_bridge", defaultUbridgeBase, BigInt("1000", 16))),
      stressIrqCount = if enableStressGen then 4 else 0,
      enableFormalLayers = enableFormalLayers
    )

  def cluster4hChiL3RvvConfig(
    clockHz: Long = 40000000L,
    baudRate: Int = 115200,
    ramBytes: BigInt = BigInt("04000000", 16),
    chiTopology: String = "Crossbar",
    chiPipelineStages: Int = 1,
    chiLCreditDepth: Int = 4,
    enableFormalLayers: Boolean = false
  ): AppA3Config =
    val effCredit = math.max(chiLCreditDepth, 2 * chiPipelineStages + 2)
    val cpu = DitDahA3Parameter(
      resetVector = defaultBootRomBase,
      hartCount = 4,
      enableM = true,
      enableA = true,
      enableF = true,
      enableD = true,
      enableC = true,
      enableBitManip = true,
      enableZicond = true,
      enableZcb = true,
      enableZfa = true,
      enableZfhmin = true,
      enableVector = true,
      vectorVlen = 256,
      vectorDlen = 128,
      vectorMemBits = 128,
      vectorFmaPipes = 2,
      vectorPrfEntries = 96,
      enableZvfhmin = true,
      enableZvfh = true,
      enableZvfbfmin = true,
      enableZvbb = true,
      enableZvkt = true,
      enableSupervisor = true,
      enableHypervisor = true,
      physicalAddressBits = 48,
      virtualAddressBits = 48,
      axiDataBits = 128,
      l1IBytes = 32768,
      l1DBytes = 32768,
      enableL1DPrefetch = true,
      l2CacheBytes = 131072,
      l3CacheBytes = 524288,
      chiInterconnect = true,
      chiTopology = chiTopology,
      chiNodeIdBits = 7,
      chiDataBits = 256,
      chiLCreditDepth = effCredit,
      chiPipelineStages = chiPipelineStages,
      chiEnableDct = true,
      chiEnableDmt = true,
      externalAxi5 = true,
      enableCoherentDma = true,
      enableDebug = true,
      jtagIdcode = BigInt("10a30001", 16),
      debugTriggers = 4,
      enablePlic = true,
      plicSources = 31,
      plicPriorityBits = 3,
      enableEcc = true,
      reriRecords = 8,
      enableFormalLayers = enableFormalLayers,
      memoryRegions = socMemoryRegions(ramBytes, enableReri = true, enableStressGen = true, enableUartBridge = false)
    )
    cpu.validateRtl()
    AppA3Config(
      moduleName = "DitDahSocA34hChiL3Rvv",
      cpu = cpu,
      clockHz = clockHz,
      baudRate = baudRate,
      uartName = "uart0",
      memRegions = Vector(
        AddressRange("bootrom", defaultBootRomBase, defaultBootRomSize),
        AddressRange("ram", defaultRamBase, ramBytes)
      ),
      clintRegion = AddressRange("clint", defaultClintBase, defaultClintSize),
      reriRegion = Some(AddressRange("reri", defaultReriBase, defaultReriSize)),
      uartRegion = AddressRange("uart0", defaultUartBase, BigInt("1000", 16)),
      plicRegion = AddressRange("plic", defaultPlicBase, defaultPlicSize),
      stressRegion = Some(AddressRange("stress_gen", defaultStressBase, BigInt("1000", 16))),
      ubridgeRegion = None,
      stressIrqCount = 4,
      enableFormalLayers = enableFormalLayers
    )

  private val clkDef        = zaozi(DitDahFanoutClk)
  private val rstDef        = zaozi(DitDahFanoutRst)
  private val singleCoreDef = zaozi(DitDahA3SingleCore)
  private val memArbDef     = zaozi(DitDahA3AxiMemArbiter)
  private val routerDef     = zaozi(DitDahA1SocAxiRouter)
  private val clusterDef    = zaozi(DitDahA3ClusterCore)
  private val axi5RouterDef = zaozi(DitDahA3SocAxi5Router)
  private val uartDef       = zaozi(DitDahA1Uart16550)
  private val plicDef       = zaozi(DitDahA1SynthekePlic)
  private val stressGenDef  = zaozi(DitDahA1StressGen)
  private val ubridgeDef    = zaozi(DitDahUartBridge)
  private val tieOffDef     = zaozi(DitDahUartTapTieOff)

  def build(cfg: AppA3Config): Wrapper[AppA3Ports] =
    require(!cfg.cpu.chiInterconnect && cfg.cpu.hartCount == 1, "AppA3Subsystem.build expects single-core DitDahA3")
    wrapper(cfg.moduleName) {
      val sysClk = ClockDomain.Properties(frequencyHz = cfg.clockHz).declare
      val sysRst = ResetDomain.Properties(activeHigh = true, synchronous = true, clock = sysClk).declare
      val rstShape = ResetProtocol.Shape(activeHigh = true, synchronous = true)
      val axiShape = Axi4Protocol.Shape(
        addressBits = cfg.cpu.physicalAddressBits,
        dataBits = cfg.cpu.axiDataBits,
        idBits = cfg.cpu.axiIdBits
      )
      val hasStress = cfg.stressRegion.nonEmpty
      val hasUbridge = cfg.ubridgeRegion.nonEmpty
      val fanoutCount = 4 + (if hasStress then 2 else 0) + (if hasUbridge then 1 else 0)

      val clkDist = generator(clkDef)(using name = "a3_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = Option.when(fanoutCount >= 5)(outward(ClockProtocol).derive(in)(Right(_)))
        val o5 = Option.when(fanoutCount >= 6)(outward(ClockProtocol).derive(in)(Right(_)))
        val o6 = Option.when(fanoutCount >= 7)(outward(ClockProtocol).derive(in)(Right(_)))
        parameters { edge => Right(DitDahFanoutClkParameter(edge(in).frequencyHz.getOrElse(cfg.clockHz), outputs = fanoutCount)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }

      val rstDist = generator(rstDef)(using name = "a3_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        val o4 = Option.when(fanoutCount >= 5)(outward(ResetProtocol).derive(in)(Right(_)))
        val o5 = Option.when(fanoutCount >= 6)(outward(ResetProtocol).derive(in)(Right(_)))
        val o6 = Option.when(fanoutCount >= 7)(outward(ResetProtocol).derive(in)(Right(_)))
        parameters { edge => val r = edge(in); Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, outputs = fanoutCount)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4, o5 = o5, o6 = o6)
      }

      val cpu = generator(singleCoreDef)(using name = "a3_cpu") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val meip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val seip = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val axi = outward(Axi4Protocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(axiShape, Axi4Protocol.MasterFacts(cf, rf, maxBurstLen = 4)))
            case _ => Left("A3 CPU AXI")
        }
        val status = outward(SocStatusProtocol).derive(clock)(c => c.facts.toRight("A3 status").map(cf => Endpoint((), SocStatusProtocol.Facts(cf))))
        parameters { _ => Right(DitDahA3SingleCoreParameter(cfg.cpu, cfg.clintRegion.base.toLong, cfg.clintRegion.size.toLong)) }
        (clock = clock, reset = reset, meip = meip, seip = seip, axi = axi, status = status)
      }

      val router = generator(routerDef)(using name = "a3_router") {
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

        val clintRegs = Vector(cfg.clintRegion)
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

      val uart = generator(uartDef)(using name = s"a3_${cfg.uartName}") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(cfg.uartRegion), maxBurstLen = 256)))
        val serial = outward(UartProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) =>
              Right(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, flowControl = false), UartProtocol.DeviceFacts(cf, rf, cfg.baudRate, oversample = 16)))
            case _ => Left("A3 UART")
        }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A3 UART IRQ")
        }
        parameters { edge =>
          val a = edge(axi); val s = edge(serial)
          Right(DitDahA1Uart16550Parameter(a.addressBits, a.dataBits, a.idBits, s.clockHz.getOrElse(cfg.clockHz), s.baudRate, 2, cfg.enableFormalLayers))
        }
        (clock = clock, reset = reset, axi = axi, serial = serial, irq = irq)
      }

      val plic = generator(plicDef)(using name = "a3_plic") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(cfg.plicRegion), maxBurstLen = 256)))
        val uartIrq = inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        val stressIrq = Option.when(hasStress)(
          inward(InterruptProtocol).fixed(Endpoint(cfg.stressIrqCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        )
        val meip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A3 PLIC MEIP")
        }
        val seip = Some(
          outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
            (c.facts, r.facts) match
              case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
              case _ => Left("A3 PLIC SEIP")
          }
        )
        parameters { edge =>
          val a = edge(axi)
          Right(
            DitDahA1SynthekePlicParameter(
              addressBits = a.addressBits,
              dataBits = a.dataBits,
              idBits = a.idBits,
              hartCount = 1,
              enableSupervisorExternalInterrupt = true,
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
        generator(stressGenDef)(using name = "a3_stress_gen") {
          val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
          val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
          val ctrl = inward(Axi4Protocol).fixed(Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(stReg), maxBurstLen = 256)))
          val dma = outward(Axi4Protocol).derive((clock, reset)) { case (c, r) =>
            (c.facts, r.facts) match
              case (Some(cf), Some(rf)) => Right(Endpoint(axiShape, Axi4Protocol.MasterFacts(cf, rf, maxBurstLen = 16)))
              case _ => Left("A3 StressGen DMA")
          }
          val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
            (c.facts, r.facts) match
              case (Some(cf), Some(rf)) => Right(Endpoint(cfg.stressIrqCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
              case _ => Left("A3 StressGen IRQ")
          }
          parameters { edge =>
            val c = edge(ctrl); val d = edge(dma)
            Right(DitDahA1StressGenParameter(c.addressBits, c.dataBits, c.idBits, d.dataBits, d.idBits, edge(irq).lines, 4, enableFormalLayers = cfg.enableFormalLayers))
          }
          (clock = clock, reset = reset, ctrl = ctrl, dma = dma, irq = irq)
        }
      }

      val memArbOpt = Option.when(hasStress) {
        generator(memArbDef)(using name = "a3_mem_arbiter") {
          val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
          val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
          val m0 = inward(Axi4Protocol)
          val m1 = inward(Axi4Protocol)
          val out = outward(Axi4Protocol)

          val outPort = out.derive((m0, m1)) { case (a, b) =>
            val mb = (a.facts.map(_.maxBurstLen) ++ b.facts.map(_.maxBurstLen)).foldLeft(4)(math.max)
            Right(Endpoint(axiShape, Axi4Protocol.MasterFacts(sysClk, sysRst, maxBurstLen = mb)))
          }
          val m0Port = m0.derive(outPort)(o => Right(o))
          val m1Port = m1.derive(outPort)(o => Right(o))
          parameters { _ => Right(DitDahA3AxiMemArbiterParameter(axiShape.addressBits, axiShape.dataBits, axiShape.idBits)) }
          (clock = clock, reset = reset, m0 = m0Port, m1 = m1Port, out = outPort)
        }
      }

      val ubridgeOpt = cfg.ubridgeRegion.map { ubReg =>
        generator(ubridgeDef)(using name = "a3_uart_bridge") {
          val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
          val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
          val axi = inward(Axi4Protocol).fixed(Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(ubReg), maxBurstLen = 256)))
          val ch0 = inward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
          val ch1 = inward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
          parameters { edge =>
            val a = edge(axi)
            Right(DitDahUartBridgeParameter(a.addressBits, a.dataBits, a.idBits, ubReg.base.toLong, enableFormalLayers = cfg.enableFormalLayers))
          }
          (clock = clock, reset = reset, axi = axi, ch0 = ch0, ch1 = ch1)
        }
      }

      cpu.clock    <-- clkDist.o0
      router.clock <-- clkDist.o1
      uart.clock   <-- clkDist.o2
      plic.clock   <-- clkDist.o3
      cpu.reset    <-- rstDist.o0
      router.reset <-- rstDist.o1
      uart.reset   <-- rstDist.o2
      plic.reset   <-- rstDist.o3

      (stressOpt, memArbOpt, ubridgeOpt) match
        case (Some(st), Some(arb), Some(ub)) =>
          st.clock <-- clkDist.o4.get; st.reset <-- rstDist.o4.get
          arb.clock <-- clkDist.o5.get; arb.reset <-- rstDist.o5.get
          ub.clock <-- clkDist.o6.get; ub.reset <-- rstDist.o6.get
        case (Some(st), Some(arb), None) =>
          st.clock <-- clkDist.o4.get; st.reset <-- rstDist.o4.get
          arb.clock <-- clkDist.o5.get; arb.reset <-- rstDist.o5.get
        case (None, None, Some(ub)) =>
          ub.clock <-- clkDist.o4.get; ub.reset <-- rstDist.o4.get
        case _ => ()

      router.cpu <-- cpu.axi
      uart.axi   <-- router.uart
      plic.axi   <-- router.plic
      for st <- stressOpt; rSt <- router.stress do st.ctrl <-- rSt
      for ub <- ubridgeOpt; rUb <- router.ubridge do ub.axi <-- rUb

      plic.uartIrq <-- uart.irq
      for st <- stressOpt; pSt <- plic.stressIrq do pSt <-- st.irq
      cpu.meip <-- plic.meip
      cpu.seip <-- plic.seip.get

      ubridgeOpt.foreach { ub =>
        val tieOff = generator(tieOffDef)(using name = "a3_ubridge_tieoff") {
          val ch0 = outward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
          val ch1 = outward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
          parameters { _ => Right(DitDahUartTapTieOffParameter()) }
          (ch0 = ch0, ch1 = ch1)
        }
        ub.ch0 <-- tieOff.ch0
        ub.ch1 <-- tieOff.ch1
      }

      val memEndpoint = (stressOpt, memArbOpt) match
        case (Some(st), Some(arb)) =>
          arb.m0 <-- router.mem
          arb.m1 <-- st.dma
          arb.out
        case _ =>
          router.mem

      val clockB = clkDist.in.boundary(Endpoint((), sysClk))(using name = "clock")
      val resetB = rstDist.in.boundary(Endpoint(rstShape, sysRst))(using name = "reset")
      val memB = memEndpoint.boundary(
        Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, cfg.memRegions, maxBurstLen = 256))
      )(using name = "mem")
      val uartB = uart.serial.boundary(
        Endpoint(UartProtocol.Shape(8, UartParity.None, 1, flowControl = false), UartProtocol.PeerFacts(cfg.baudRate))
      )(using name = cfg.uartName)
      val statusB = cpu.status.boundary(Endpoint((), SocStatusProtocol.Facts(sysClk)))(using name = "status")

      AppA3Ports(clockB, resetB, memB, uartB, statusB)
    }

  def buildCluster(cfg: AppA3Config): Wrapper[AppA3ClusterPorts] =
    require(cfg.cpu.chiInterconnect && cfg.cpu.externalAxi5, "AppA3Subsystem.buildCluster expects CHI-E + AXI5 DitDahA3Cluster")
    wrapper(cfg.moduleName) {
      val sysClk = ClockDomain.Properties(frequencyHz = cfg.clockHz).declare
      val sysRst = ResetDomain.Properties(activeHigh = true, synchronous = true, clock = sysClk).declare
      val jtagClkOpt = Option.when(cfg.cpu.enableDebug)(ClockDomain.Properties(frequencyHz = cfg.jtagTckHz).declare)
      val rstShape = ResetProtocol.Shape(activeHigh = true, synchronous = true)
      val axiIdBits = cfg.cpu.axi5Parameter.idBits
      val axi5Shape = Axi5Protocol.Shape(
        addressBits = cfg.cpu.physicalAddressBits,
        dataBits = cfg.cpu.axiDataBits,
        idBits = axiIdBits,
        regionBits = 4,
        userBits = 0,
        atomicTransactions = true,
        wakeup = true,
        poison = false
      )
      val axi4Shape = Axi4Protocol.Shape(
        addressBits = cfg.cpu.physicalAddressBits,
        dataBits = cfg.cpu.axiDataBits,
        idBits = axiIdBits
      )
      val hasStress = cfg.stressRegion.nonEmpty
      val fanoutCount = 3 + (if hasStress then 1 else 0)

      val clkDist = generator(clkDef)(using name = "a3_clk_dist") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = Option.when(fanoutCount >= 4)(outward(ClockProtocol).derive(in)(Right(_)))
        parameters { edge => Right(DitDahFanoutClkParameter(edge(in).frequencyHz.getOrElse(cfg.clockHz), outputs = fanoutCount)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3)
      }

      val rstDist = generator(rstDef)(using name = "a3_rst_dist") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = Option.when(fanoutCount >= 4)(outward(ResetProtocol).derive(in)(Right(_)))
        parameters { edge => val r = edge(in); Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, outputs = fanoutCount)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3)
      }

      val cluster = generator(clusterDef)(using name = "a3_cluster") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi5 = Some(
          outward(Axi5Protocol).derive((clock, reset)) { case (c, r) =>
            (c.facts, r.facts) match
              case (Some(cf), Some(rf)) =>
                Right(
                  Endpoint(
                    axi5Shape,
                    Axi5Protocol.MasterFacts(
                      clock = cf,
                      reset = rf,
                      maxBurstLen = 4,
                      supportsExclusive = false,
                      supportsAtomicTransactions = true,
                      drivesWakeup = true,
                      supportsPoison = false
                    )
                  )
                )
              case _ => Left("A3 Cluster AXI5")
          }
        )
        val dmaAxi = Option.when(cfg.cpu.enableCoherentDma)(
          inward(Axi4Protocol).fixed(Endpoint(axi4Shape, Axi4Protocol.SlaveFacts(sysClk, sysRst, cfg.memRegions, maxBurstLen = 16)))
        )
        val uartIrq = Option.when(cfg.cpu.enablePlic)(
          inward(InterruptProtocol).fixed(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        )
        val stressIrq = Option.when(cfg.cpu.enablePlic && hasStress)(
          inward(InterruptProtocol).fixed(Endpoint(cfg.stressIrqCount, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))
        )
        val jtag = jtagClkOpt.map { jClk =>
          inward(JtagProtocol).fixed(
            Endpoint(
              JtagProtocol.Shape(5),
              JtagProtocol.TargetFacts(tck = jClk, maxTckHz = Some(cfg.clockHz / 4L), idcode = Some(cfg.cpu.jtagIdcode.toLong))
            )
          )
        }
        val status = outward(SocStatusProtocol).derive(clock)(c => c.facts.toRight("A3 cluster status").map(cf => Endpoint((), SocStatusProtocol.Facts(cf))))
        parameters { _ => Right(DitDahA3ClusterCoreParameter(cfg.cpu, if hasStress then cfg.stressIrqCount else 0)) }
        (clock = clock, reset = reset, axi5 = axi5, dmaAxi = dmaAxi, uartIrq = uartIrq, stressIrq = stressIrq, jtag = jtag, status = status)
      }

      val router = generator(axi5RouterDef)(using name = "a3_axi5_router") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val cpu = inward(Axi5Protocol)
        val mem = outward(Axi5Protocol)
        val uart = outward(Axi4Protocol)
        val stress = Option.when(hasStress)(outward(Axi4Protocol))

        val memPort = mem.derive(cpu)(Axi5Protocol.forwardMaster)
        val uartPort = uart.derive(cpu)(m =>
          m.facts match
            case Some(mf) => Right(Endpoint(axi4Shape, Axi4Protocol.MasterFacts(mf.clock, mf.reset, mf.maxBurstLen)))
            case None     => Right(Endpoint.open(axi4Shape))
        )
        val stressPort = stress.map(_.derive(cpu)(m =>
          m.facts match
            case Some(mf) => Right(Endpoint(axi4Shape, Axi4Protocol.MasterFacts(mf.clock, mf.reset, mf.maxBurstLen)))
            case None     => Right(Endpoint.open(axi4Shape))
        ))

        val internalRegs = Vector(cfg.clintRegion, cfg.plicRegion) ++ cfg.reriRegion.toVector
        val cpuPort = stressPort match
          case Some(st) =>
            cpu.derive((memPort, uartPort, st)) { case (m, u, s) =>
              val regs = m.facts.map(_.regions).getOrElse(Vector.empty) ++
                u.facts.map(_.regions).getOrElse(Vector.empty) ++
                s.facts.map(_.regions).getOrElse(Vector.empty) ++ internalRegs
              Right(
                Endpoint(
                  axi5Shape,
                  Axi5Protocol.SlaveFacts(
                    clock = sysClk,
                    reset = sysRst,
                    regions = regs,
                    maxBurstLen = 256,
                    supportsExclusive = false,
                    supportsAtomicTransactions = true,
                    acceptsWakeup = true,
                    supportsPoison = false
                  )
                )
              )
            }
          case None =>
            cpu.derive((memPort, uartPort)) { case (m, u) =>
              val regs = m.facts.map(_.regions).getOrElse(Vector.empty) ++
                u.facts.map(_.regions).getOrElse(Vector.empty) ++ internalRegs
              Right(
                Endpoint(
                  axi5Shape,
                  Axi5Protocol.SlaveFacts(
                    clock = sysClk,
                    reset = sysRst,
                    regions = regs,
                    maxBurstLen = 256,
                    supportsExclusive = false,
                    supportsAtomicTransactions = true,
                    acceptsWakeup = true,
                    supportsPoison = false
                  )
                )
              )
            }

        parameters { edge =>
          val c = edge(cpuPort)
          Right(
            DitDahA3SocAxi5RouterParameter(
              addressBits = c.addressBits,
              dataBits = c.dataBits,
              idBits = c.idBits,
              atomicTransactions = c.atomicTransactions,
              wakeup = c.wakeup,
              uartRegion = edge(uartPort).regions.head,
              stressRegion = stressPort.map(s => edge(s).regions.head),
              memRegions = edge(memPort).regions
            )
          )
        }
        (clock = clock, reset = reset, cpu = cpuPort, mem = memPort, uart = uartPort, stress = stressPort)
      }

      val uart = generator(uartDef)(using name = "a3_uart0") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(axi4Shape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(cfg.uartRegion), maxBurstLen = 256)))
        val serial = outward(UartProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) =>
              Right(Endpoint(UartProtocol.Shape(8, UartParity.None, 1, flowControl = false), UartProtocol.DeviceFacts(cf, rf, cfg.baudRate, oversample = 16)))
            case _ => Left("A3 Cluster UART")
        }
        val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
            case _ => Left("A3 Cluster UART IRQ")
        }
        parameters { edge =>
          val a = edge(axi); val s = edge(serial)
          Right(DitDahA1Uart16550Parameter(a.addressBits, a.dataBits, a.idBits, s.clockHz.getOrElse(cfg.clockHz), s.baudRate, 2, cfg.enableFormalLayers))
        }
        (clock = clock, reset = reset, axi = axi, serial = serial, irq = irq)
      }

      val stressOpt = cfg.stressRegion.map { stReg =>
        generator(stressGenDef)(using name = "a3_stress_gen") {
          val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
          val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
          val ctrl = inward(Axi4Protocol).fixed(Endpoint(axi4Shape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(stReg), maxBurstLen = 256)))
          val dma = outward(Axi4Protocol).derive((clock, reset)) { case (c, r) =>
            (c.facts, r.facts) match
              case (Some(cf), Some(rf)) => Right(Endpoint(axi4Shape, Axi4Protocol.MasterFacts(cf, rf, maxBurstLen = 16)))
              case _ => Left("A3 Cluster StressGen DMA")
          }
          val irq = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
            (c.facts, r.facts) match
              case (Some(cf), Some(rf)) => Right(Endpoint(cfg.stressIrqCount, InterruptProtocol.SourceFacts(cf, rf, IrqTrigger.LevelHigh)))
              case _ => Left("A3 Cluster StressGen IRQ")
          }
          parameters { edge =>
            val c = edge(ctrl); val d = edge(dma)
            Right(DitDahA1StressGenParameter(c.addressBits, c.dataBits, c.idBits, d.dataBits, d.idBits, edge(irq).lines, 4, enableFormalLayers = cfg.enableFormalLayers))
          }
          (clock = clock, reset = reset, ctrl = ctrl, dma = dma, irq = irq)
        }
      }

      cluster.clock <-- clkDist.o0; router.clock <-- clkDist.o1; uart.clock <-- clkDist.o2
      cluster.reset <-- rstDist.o0; router.reset <-- rstDist.o1; uart.reset <-- rstDist.o2
      stressOpt.foreach { st =>
        st.clock <-- clkDist.o3.get
        st.reset <-- rstDist.o3.get
      }

      router.cpu <-- cluster.axi5.get
      uart.axi   <-- router.uart
      for st <- stressOpt; rSt <- router.stress do st.ctrl <-- rSt
      for st <- stressOpt; dmaIn <- cluster.dmaAxi do dmaIn <-- st.dma
      for uIn <- cluster.uartIrq do uIn <-- uart.irq
      for st <- stressOpt; sIn <- cluster.stressIrq do sIn <-- st.irq

      val clockB = clkDist.in.boundary(Endpoint((), sysClk))(using name = "clock")
      val resetB = rstDist.in.boundary(Endpoint(rstShape, sysRst))(using name = "reset")
      val memB = router.mem.boundary(
        Endpoint(
          axi5Shape,
          Axi5Protocol.SlaveFacts(
            clock = sysClk,
            reset = sysRst,
            regions = cfg.memRegions,
            maxBurstLen = 256,
            supportsExclusive = false,
            supportsAtomicTransactions = true,
            acceptsWakeup = true,
            supportsPoison = false
          )
        )
      )(using name = "mem")
      val uartB = uart.serial.boundary(
        Endpoint(UartProtocol.Shape(8, UartParity.None, 1, flowControl = false), UartProtocol.PeerFacts(cfg.baudRate))
      )(using name = "uart0")
      val jtagB = (cluster.jtag, jtagClkOpt) match
        case (Some(j), Some(jClk)) =>
          Vector(j.boundary(Endpoint(JtagProtocol.Shape(5), JtagProtocol.ControllerFacts(jClk)))(using name = "jtag"))
        case _ => Vector.empty
      val statusB = cluster.status.boundary(Endpoint((), SocStatusProtocol.Facts(sysClk)))(using name = "status")

      AppA3ClusterPorts(clockB, resetB, memB, uartB, jtagB, statusB)
    }
