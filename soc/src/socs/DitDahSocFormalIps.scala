// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
package com.vowstar.ditdah.soc

import com.vowstar.ditdah.a1.DitDahA1SynthekeFpga
import com.vowstar.ditdah.protocol.*
import com.vowstar.ditdah.soc.ip.*
import com.vowstar.ditdah.soc.subsystems.*
import me.jiuyang.syntheke.*
import me.jiuyang.syntheke.zaozi.zaozi
import upickle.default.writeJs

object FormalIpsSoc:
  private val fanClkDef    = zaozi(DitDahFanoutClk)
  private val fanRstDef    = zaozi(DitDahFanoutRst)
  private val xbar32Def    = zaozi(DitDahAxiLiteXbar32)
  private val l2aBridgeDef = zaozi(DitDahAxiLiteToAxi4Bridge)
  private val sram32Def    = zaozi(DitDahAxiLiteSram32)
  private val bootromDef   = zaozi(DitDahBootRom)
  private val clint32Def   = zaozi(DitDahClintTimer32)
  private val tapDef       = zaozi(DitDahUartRxTap)
  private val ubridgeDef   = zaozi(DitDahUartBridge)
  private val timebaseDef  = zaozi(DitDahSocTimebase)
  private val a1RouterDef  = zaozi(DitDahA1SocAxiRouter)

  def build(
    clockHz: Long = 40000000L,
    timebaseHz: Long = 1000000L,
    tapClockHz: Long = 400000L,
    tapBaudRate: Int = 100000,
    enableFormalLayers: Boolean = true
  ): SocBuildResult =
    val topName = "DitDahSocFormalIps"
    val sramRegion    = AddressRange("sram", BigInt("00000000", 16), BigInt("00020000", 16))
    val clintRegion   = AddressRange("clint", BigInt("02000000", 16), BigInt("00010000", 16))
    val mcuUartRegion = AddressRange("uart", BigInt("10000000", 16), BigInt("00001000", 16))

    val bootromRegion = AddressRange("bootrom", BigInt("00010000", 16), BigInt("00010000", 16))
    val ramRegion     = AddressRange("ram", BigInt("80000000", 16), BigInt("00100000", 16))
    val a1MemRegions  = Vector(bootromRegion, ramRegion)
    val a1UartRegion  = AddressRange("uart0", BigInt("10000000", 16), BigInt("00001000", 16))
    val a1PlicRegion  = AddressRange("plic", BigInt("0c000000", 16), BigInt("04000000", 16))
    val a1StressRegion = AddressRange("stress_gen", BigInt("10010000", 16), BigInt("00001000", 16))
    val a1UbridgeRegion = AddressRange("uart_bridge", BigInt("10020000", 16), BigInt("00001000", 16))

    val design = wrapper(topName) {
      val sysClk   = ClockDomain.Properties(frequencyHz = clockHz).declare
      val sysRst   = ResetDomain.Properties(activeHigh = true, synchronous = true, clock = sysClk).declare
      val rstShape = ResetProtocol.Shape(activeHigh = true, synchronous = true)
      val liteShape = Axi4LiteProtocol.Shape(addressBits = 32, dataBits = 32)
      val axiShape  = Axi4Protocol.Shape(addressBits = 34, dataBits = 64, idBits = 2)

      val clk0 = generator(fanClkDef)(using name = "formal_clk0") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = Some(outward(ClockProtocol).derive(in)(Right(_)))
        parameters { edge => edge(in).frequencyHz.toRight("clk0 Hz").map(DitDahFanoutClkParameter(_, 5)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4)
      }
      val clk1 = generator(fanClkDef)(using name = "formal_clk1") {
        val in = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val o0 = outward(ClockProtocol).derive(in)(Right(_))
        val o1 = outward(ClockProtocol).derive(in)(Right(_))
        val o2 = outward(ClockProtocol).derive(in)(Right(_))
        val o3 = outward(ClockProtocol).derive(in)(Right(_))
        val o4 = Some(outward(ClockProtocol).derive(in)(Right(_)))
        parameters { edge => edge(in).frequencyHz.toRight("clk1 Hz").map(DitDahFanoutClkParameter(_, 5)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4)
      }
      val rst0 = generator(fanRstDef)(using name = "formal_rst0") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        val o4 = Some(outward(ResetProtocol).derive(in)(Right(_)))
        parameters { edge => val r = edge(in); Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, 5)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4)
      }
      val rst1 = generator(fanRstDef)(using name = "formal_rst1") {
        val in = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val o0 = outward(ResetProtocol).derive(in)(Right(_))
        val o1 = outward(ResetProtocol).derive(in)(Right(_))
        val o2 = outward(ResetProtocol).derive(in)(Right(_))
        val o3 = outward(ResetProtocol).derive(in)(Right(_))
        val o4 = Some(outward(ResetProtocol).derive(in)(Right(_)))
        parameters { edge => val r = edge(in); Right(DitDahFanoutRstParameter(r.activeHigh, r.synchronous, 5)) }
        (in = in, o0 = o0, o1 = o1, o2 = o2, o3 = o3, o4 = o4)
      }

      val xbar = generator(xbar32Def)(using name = "ip_xbar32") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val cpu = inward(Axi4LiteProtocol)
        val sram = outward(Axi4LiteProtocol)
        val clint = outward(Axi4LiteProtocol)
        val uart = outward(Axi4LiteProtocol)
        val sramP = sram.derive(cpu)(Axi4LiteProtocol.forwardMaster)
        val clintP = clint.derive(cpu)(Axi4LiteProtocol.forwardMaster)
        val uartP = uart.derive(cpu)(Axi4LiteProtocol.forwardMaster)
        val cpuP = cpu.derive((sramP, clintP, uartP)) { case (s, c, u) =>
          Axi4LiteProtocol.mergeSlaveFacts(liteShape, sysClk, sysRst, Seq(s, c, u))
        }
        parameters { edge =>
          Right(DitDahAxiLiteXbar32Parameter(
            32, 32,
            edge(sramP).regions.head.copy(name = "sram"),
            edge(clintP).regions.head.copy(name = "clint"),
            edge(uartP).regions.head.copy(name = "uart"),
            enableFormalLayers = enableFormalLayers
          ))
        }
        (clock = clock, reset = reset, cpu = cpuP, sram = sramP, clint = clintP, uart = uartP)
      }

      val sram = generator(sram32Def)(using name = "ip_sram32") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4LiteProtocol).fixed(Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(sramRegion))))
        parameters { _ => Right(DitDahAxiLiteSram32Parameter(131072, useVerilogMem = false, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, axi = axi)
      }

      val clint = generator(clint32Def)(using name = "ip_clint32") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val timeTick = inward(PulseProtocol).fixed(Endpoint((), PulseProtocol.Facts(sysClk, sysRst, timebaseHz)))
        val axi = inward(Axi4LiteProtocol).fixed(Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sysClk, sysRst, Vector(clintRegion))))
        val msip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf)))
            case _ => Left("clint msip")
        }
        val mtip = outward(InterruptProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint(1, InterruptProtocol.SourceFacts(cf, rf)))
            case _ => Left("clint mtip")
        }
        val timeValue = outward(TimeValueProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), TimeValueProtocol.Facts(cf, rf)))
            case _ => Left("clint timeValue")
        }
        parameters { _ => Right(DitDahClintTimer32Parameter(clintRegion.base.toLong, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, timeTick = timeTick, axi = axi, msip = msip, mtip = mtip, timeValue = timeValue)
      }

      val l2a = generator(l2aBridgeDef)(using name = "ip_l2a_bridge") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val lite = inward(Axi4LiteProtocol)
        val axi = outward(Axi4Protocol)
        val axiP = axi.derive(lite)(l => l.facts.map(mf => Endpoint(axiShape, Axi4Protocol.MasterFacts(mf.clock, mf.reset, 1))).fold(Right(Endpoint.open(axiShape)))(Right(_)))
        val liteP = lite.derive(axiP)(a => a.facts.map(sf => Endpoint(liteShape, Axi4LiteProtocol.SlaveFacts(sf.clock, sf.reset, sf.regions))).fold(Right(Endpoint.open(liteShape)))(Right(_)))
        parameters { _ => Right(DitDahAxiLiteToAxi4BridgeParameter(32, 32, axiShape.addressBits, axiShape.dataBits, axiShape.idBits, enableFormalLayers = enableFormalLayers)) }
        (clock = clock, reset = reset, lite = liteP, axi = axiP)
      }

      val bootrom = generator(bootromDef)(using name = "ip_bootrom") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(bootromRegion), maxBurstLen = 256)))
        parameters { _ =>
          Right(DitDahBootRomParameter(
            addressBits = axiShape.addressBits,
            dataBits = axiShape.dataBits,
            idBits = axiShape.idBits,
            baseAddress = bootromRegion.base.toLong,
            romBytes = bootromRegion.size.toInt,
            useVerilogRom = false,
            enableFormalLayers = enableFormalLayers
          ))
        }
        (clock = clock, reset = reset, axi = axi)
      }

      val timebase = generator(timebaseDef)(using name = "ip_timebase") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val pulse = outward(PulseProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), PulseProtocol.Facts(cf, rf, timebaseHz)))
            case _ => Left("timebase pulse")
        }
        parameters { edge => Right(DitDahSocTimebaseParameter(edge(pulse).clockHz.getOrElse(clockHz), edge(pulse).targetHz, enableFormalLayers)) }
        (clock = clock, reset = reset, pulse = pulse)
      }

      val tap = generator(tapDef)(using name = "ip_uart_tap") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val serial = inward(SerialRxProtocol).fixed(Endpoint((), SerialRxProtocol.Facts(sysClk, sysRst, tapBaudRate)))
        val out = outward(UartTapByteProtocol).derive((clock, reset)) { case (c, r) =>
          (c.facts, r.facts) match
            case (Some(cf), Some(rf)) => Right(Endpoint((), UartTapByteProtocol.Facts(cf, rf)))
            case _ => Left("uart tap out")
        }
        parameters { _ => Right(DitDahUartRxTapParameter(tapClockHz, tapBaudRate, enableFormalLayers)) }
        (clock = clock, reset = reset, serial = serial, out = out)
      }

      val uartBridge = generator(ubridgeDef)(using name = "ip_uart_bridge") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val axi = inward(Axi4Protocol).fixed(Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a1UbridgeRegion), maxBurstLen = 256)))
        val ch0 = inward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
        val ch1 = inward(UartTapByteProtocol).fixed(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))
        parameters { _ =>
          Right(DitDahUartBridgeParameter(
            addressBits = axiShape.addressBits,
            dataBits = axiShape.dataBits,
            idBits = axiShape.idBits,
            baseAddress = a1UbridgeRegion.base.toLong,
            enableFormalLayers = enableFormalLayers
          ))
        }
        (clock = clock, reset = reset, axi = axi, ch0 = ch0, ch1 = ch1)
      }

      val a1Router = generator(a1RouterDef)(using name = "ip_a1_router") {
        val clock = inward(ClockProtocol).fixed(Endpoint((), sysClk))
        val reset = inward(ResetProtocol).fixed(Endpoint(rstShape, sysRst))
        val cpu = inward(Axi4Protocol)
        val mem = outward(Axi4Protocol)
        val uart = outward(Axi4Protocol)
        val plic = outward(Axi4Protocol)
        val stress = Some(outward(Axi4Protocol))
        val ubridge = Some(outward(Axi4Protocol))
        val memP = mem.derive(cpu)(Axi4Protocol.forwardMaster)
        val uartP = uart.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false))))
        val plicP = plic.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false))))
        val stressP = stress.map(_.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false)))))
        val ubP = ubridge.map(_.derive(cpu)(m => Right(m.map(identity, _.copy(supportsExclusive = false)))))
        val clintRegs = Vector(AddressRange("clint", BigInt("02000000", 16), DitDahA1SynthekeFpga.defaultClintSize))
        val cpuP = cpu.derive((memP, uartP, plicP, stressP.get, ubP.get)) { case (m, u, p, s, b) =>
          Axi4Protocol.mergeSlaveFacts(axiShape, sysClk, sysRst, Seq(m, u, p, s, b), clintRegs)
        }
        parameters { edge =>
          val c = edge(cpuP)
          Right(DitDahA1SocAxiRouterParameter(
            addressBits = c.addressBits,
            dataBits = c.dataBits,
            idBits = c.idBits,
            uartRegion = edge(uartP).regions.head,
            plicRegion = edge(plicP).regions.head,
            stressRegion = Some(edge(stressP.get).regions.head),
            ubridgeRegion = Some(edge(ubP.get).regions.head),
            memRegions = edge(memP).regions,
            enableFormalLayers = enableFormalLayers
          ))
        }
        (clock = clock, reset = reset, cpu = cpuP, mem = memP, uart = uartP, plic = plicP, stress = stressP, ubridge = ubP)
      }

      clk1.in <-- clk0.o4.get; rst1.in <-- rst0.o4.get
      xbar.clock     <-- clk0.o0; xbar.reset     <-- rst0.o0
      sram.clock     <-- clk0.o1; sram.reset     <-- rst0.o1
      clint.clock    <-- clk0.o2; clint.reset    <-- rst0.o2
      l2a.clock      <-- clk0.o3; l2a.reset      <-- rst0.o3
      bootrom.clock  <-- clk1.o0; bootrom.reset  <-- rst1.o0
      timebase.clock <-- clk1.o1; timebase.reset <-- rst1.o1
      tap.clock      <-- clk1.o2; tap.reset      <-- rst1.o2
      uartBridge.clock <-- clk1.o3; uartBridge.reset <-- rst1.o3
      a1Router.clock <-- clk1.o4.get; a1Router.reset <-- rst1.o4.get

      sram.axi       <-- xbar.sram
      clint.axi      <-- xbar.clint
      l2a.lite       <-- xbar.uart
      clint.timeTick <-- timebase.pulse
      uartBridge.ch0 <-- tap.out
      uartBridge.axi <-- a1Router.ubridge.get

      clk0.in.boundary(Endpoint((), sysClk))(using name = "clock")
      rst0.in.boundary(Endpoint(rstShape, sysRst))(using name = "reset")
      xbar.cpu.boundary(Endpoint(liteShape, Axi4LiteProtocol.MasterFacts(sysClk, sysRst)))(using name = "mcu_cpu")
      l2a.axi.boundary(Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(mcuUartRegion), maxBurstLen = 256)))(using name = "mcu_uart")
      bootrom.axi.boundary(Endpoint(axiShape, Axi4Protocol.MasterFacts(sysClk, sysRst, maxBurstLen = 8)))(using name = "bootrom_axi")
      tap.serial.boundary(Endpoint((), SerialRxProtocol.Facts(sysClk, sysRst, tapBaudRate)))(using name = "tap_rx")
      uartBridge.ch1.boundary(Endpoint((), UartTapByteProtocol.Facts(sysClk, sysRst)))(using name = "ubridge_ch1")
      clint.msip.boundary(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))(using name = "clint_msip")
      clint.mtip.boundary(Endpoint(1, InterruptProtocol.SinkFacts(sysClk, sysRst, Set(IrqTrigger.LevelHigh))))(using name = "clint_mtip")
      clint.timeValue.boundary(Endpoint((), TimeValueProtocol.Facts(sysClk, sysRst)))(using name = "clint_time_value")
      a1Router.cpu.boundary(Endpoint(axiShape, Axi4Protocol.MasterFacts(sysClk, sysRst, maxBurstLen = 8)))(using name = "a1_cpu")
      a1Router.mem.boundary(Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, a1MemRegions, maxBurstLen = 256)))(using name = "a1_mem")
      a1Router.uart.boundary(Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a1UartRegion), maxBurstLen = 256)))(using name = "a1_uart")
      a1Router.plic.boundary(Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a1PlicRegion), maxBurstLen = 256)))(using name = "a1_plic")
      a1Router.stress.get.boundary(Endpoint(axiShape, Axi4Protocol.SlaveFacts(sysClk, sysRst, Vector(a1StressRegion), maxBurstLen = 256)))(using name = "a1_stress")
    }

    val resolved = design.negotiate
    require(
      resolved.pendingConnections.isEmpty,
      s"FormalIpsSoc unresolved connections: ${resolved.pendingConnections.map(_.checks.mkString("; ")).mkString(", ")}"
    )

    val addrMap = ujson.Obj(
      "design" -> ujson.Str("formal_ips"),
      "top_module" -> ujson.Str(topName),
      "ips" -> ujson.Arr(
        ujson.Str("DitDahAxiLiteXbar32"),
        ujson.Str("DitDahAxiLiteToAxi4Bridge"),
        ujson.Str("DitDahAxiLiteSram32"),
        ujson.Str("DitDahBootRom"),
        ujson.Str("DitDahClintTimer32"),
        ujson.Str("DitDahUartRxTap"),
        ujson.Str("DitDahUartBridge"),
        ujson.Str("DitDahSocTimebase"),
        ujson.Str("DitDahA1SocAxiRouter")
      )
    )
    val spec = ujson.Obj(
      "design" -> ujson.Str("formal_ips"),
      "topModule" -> ujson.Str(topName),
      "topology" -> writeJs(resolved.spec),
      "domains" -> Export.domains(resolved),
      "edges" -> ujson.Arr.from(resolved.edges.map(writeJs(_))),
      "generators" -> ujson.Arr.from(resolved.generatorModules.map(writeJs(_)))
    )
    SocBuildResult("formal_ips", topName, resolved, addrMap, spec, None)
