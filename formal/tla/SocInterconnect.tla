\* SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
\* SPDX-License-Identifier: MIT
---- MODULE SocInterconnect ----
EXTENDS Naturals, FiniteSets

\* Formal specification of the DitDah-SoC cascaded interconnect fabric:
\*   M0 (64-bit AXI4) --------\
\*                             +-> 2:1 AXI4 Arbiter -> DitDahA1SocAxiRouter -> {SHARED, MEM, DECERR}
\*   M1 (32-bit AXI4-Lite) -> DitDahAxiLiteXbar32 -> {LOCAL, DECERR,
\*                                                    DitDahAxiLiteToAxi4Bridge -> Arbiter}
\*
\* BUG_MODE controls negative-control fault injection:
\*   "NONE"               - faithful model of the verified RTL fabric
\*   "MISROUTE_RESP"      - injects cross-master write response misrouting
\*   "W_BEFORE_AW_DEADLOCK" - injects W-before-AW capture deadlock in Xbar32

CONSTANT BUG_MODE

ASSUME BUG_MODE \in {"NONE", "MISROUTE_RESP", "W_BEFORE_AW_DEADLOCK"}

Masters     == {"M0", "M1"}
M0Ids       == {0, 1}
DataVals    == {0, 1}
M0Addrs     == {"SHARED_LO", "SHARED_HI", "SHARED_BOTH", "MEM", "UNMAPPED"}
M1Addrs     == {"LOCAL", "SHARED_LO", "SHARED_HI", "UNMAPPED"}
Slaves      == {"SHARED", "MEM"}
Resps       == {"OKAY", "DECERR"}

DecodeXbar(a) ==
    IF a = "LOCAL" THEN "LOCAL"
    ELSE IF a \in {"SHARED_LO", "SHARED_HI"} THEN "BRIDGE"
    ELSE "ERR"

DecodeRouter(a) ==
    IF a \in {"SHARED_LO", "SHARED_HI", "SHARED_BOTH"} THEN "SHARED"
    ELSE IF a = "MEM" THEN "MEM"
    ELSE "ERR"

ExpectedResp(m, a) ==
    IF m = "M0" THEN
        IF DecodeRouter(a) = "ERR" THEN "DECERR" ELSE "OKAY"
    ELSE
        IF DecodeXbar(a) = "ERR" THEN "DECERR" ELSE "OKAY"

VARIABLES
    \* Master 0 (64-bit AXI4) request/response state
    m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
    m0BValid, m0BId, m0BResp,
    m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,

    \* Master 1 (32-bit AXI4-Lite) request/response state
    m1Op, m1Addr, m1WData, m1AwSent, m1WSent,
    m1BValid, m1BResp,
    m1RValid, m1RData, m1RResp, m1ExpData,

    \* DitDahAxiLiteXbar32 write & read FSMs
    xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
    xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,

    \* DitDahAxiLiteToAxi4Bridge write & read FSMs (32-to-64 lane conversion)
    brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
    brRState, brRAddr, brRValid, brRData, brRResp,

    \* 2:1 AXI4 Arbiter + DitDahA1SocAxiRouter write & read FSMs
    arbWLast, arbRLast,
    rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
    rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,

    \* Downstream slaves (SHARED 64b, MEM 64b, LOCAL 32b) + reference shadow storage
    sBValid, sBId, sBResp,
    sRValid, sRId, sRLo, sRHi, sRResp,
    memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
    shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal

vars == <<
    m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
    m0BValid, m0BId, m0BResp,
    m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
    m1Op, m1Addr, m1WData, m1AwSent, m1WSent,
    m1BValid, m1BResp,
    m1RValid, m1RData, m1RResp, m1ExpData,
    xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
    xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
    brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
    brRState, brRAddr, brRValid, brRData, brRResp,
    arbWLast, arbRLast,
    rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
    rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
    sBValid, sBId, sBResp,
    sRValid, sRId, sRLo, sRHi, sRResp,
    memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
    shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
>>

TypeOK ==
    /\ m0Op \in {"IDLE", "WR", "RD"}
    /\ m0Addr \in M0Addrs \union {"NONE"}
    /\ m0Id \in M0Ids
    /\ m0WLo \in DataVals
    /\ m0WHi \in DataVals
    /\ m0AwSent \in BOOLEAN
    /\ m0WSent \in BOOLEAN
    /\ m0BValid \in BOOLEAN
    /\ m0BId \in M0Ids
    /\ m0BResp \in Resps
    /\ m0RValid \in BOOLEAN
    /\ m0RId \in M0Ids
    /\ m0RLo \in DataVals
    /\ m0RHi \in DataVals
    /\ m0RResp \in Resps
    /\ m0ExpLo \in DataVals
    /\ m0ExpHi \in DataVals
    /\ m1Op \in {"IDLE", "WR", "RD"}
    /\ m1Addr \in M1Addrs \union {"NONE"}
    /\ m1WData \in DataVals
    /\ m1AwSent \in BOOLEAN
    /\ m1WSent \in BOOLEAN
    /\ m1BValid \in BOOLEAN
    /\ m1BResp \in Resps
    /\ m1RValid \in BOOLEAN
    /\ m1RData \in DataVals
    /\ m1RResp \in Resps
    /\ m1ExpData \in DataVals
    /\ xbWState \in {"IDLE", "ISSUE", "WAIT_B", "ERR_B"}
    /\ xbWTarget \in {"NONE", "LOCAL", "BRIDGE", "ERR"}
    /\ xbAwCap \in BOOLEAN
    /\ xbWCap \in BOOLEAN
    /\ xbAwDone \in BOOLEAN
    /\ xbWDone \in BOOLEAN
    /\ xbWAddr \in M1Addrs \union {"NONE"}
    /\ xbWData \in DataVals
    /\ xbRState \in {"IDLE", "ISSUE", "WAIT_R", "ERR_R"}
    /\ xbRTarget \in {"NONE", "LOCAL", "BRIDGE", "ERR"}
    /\ xbRAddr \in M1Addrs \union {"NONE"}
    /\ xbRData \in DataVals
    /\ xbRResp \in Resps
    /\ brWState \in {"IDLE", "ISSUE", "WAIT_B"}
    /\ brAwCap \in BOOLEAN
    /\ brWCap \in BOOLEAN
    /\ brAwDone \in BOOLEAN
    /\ brWDone \in BOOLEAN
    /\ brWAddr \in {"NONE", "SHARED_LO", "SHARED_HI"}
    /\ brWData \in DataVals
    /\ brBValid \in BOOLEAN
    /\ brBResp \in Resps
    /\ brRState \in {"IDLE", "ISSUE", "WAIT_R"}
    /\ brRAddr \in {"NONE", "SHARED_LO", "SHARED_HI"}
    /\ brRValid \in BOOLEAN
    /\ brRData \in DataVals
    /\ brRResp \in Resps
    /\ arbWLast \in Masters
    /\ arbRLast \in Masters
    /\ rtWState \in {"IDLE", "AW_FWD", "W_FWD", "WAIT_B"}
    /\ rtWOwner \in {"NONE", "M0", "M1"}
    /\ rtWTarget \in {"NONE", "SHARED", "MEM", "ERR"}
    /\ rtWId \in M0Ids
    /\ rtWLo \in DataVals
    /\ rtWHi \in DataVals
    /\ rtStrbLo \in BOOLEAN
    /\ rtStrbHi \in BOOLEAN
    /\ rtRState \in {"IDLE", "AR_FWD", "WAIT_R"}
    /\ rtROwner \in {"NONE", "M0", "M1"}
    /\ rtRTarget \in {"NONE", "SHARED", "MEM", "ERR"}
    /\ rtRId \in M0Ids
    /\ rtRAddr \in M0Addrs \union {"NONE"}
    /\ sBValid \in [Slaves -> BOOLEAN]
    /\ sBId \in [Slaves -> M0Ids]
    /\ sBResp \in [Slaves -> Resps]
    /\ sRValid \in [Slaves -> BOOLEAN]
    /\ sRId \in [Slaves -> M0Ids]
    /\ sRLo \in [Slaves -> DataVals]
    /\ sRHi \in [Slaves -> DataVals]
    /\ sRResp \in [Slaves -> Resps]
    /\ memSharedLo \in DataVals
    /\ memSharedHi \in DataVals
    /\ memDistLo \in DataVals
    /\ memDistHi \in DataVals
    /\ memLocal \in DataVals
    /\ shadowSharedLo \in DataVals
    /\ shadowSharedHi \in DataVals
    /\ shadowDistLo \in DataVals
    /\ shadowDistHi \in DataVals
    /\ shadowLocal \in DataVals

Init ==
    /\ m0Op = "IDLE" /\ m0Addr = "NONE" /\ m0Id = 0 /\ m0WLo = 0 /\ m0WHi = 0
    /\ m0AwSent = FALSE /\ m0WSent = FALSE
    /\ m0BValid = FALSE /\ m0BId = 0 /\ m0BResp = "OKAY"
    /\ m0RValid = FALSE /\ m0RId = 0 /\ m0RLo = 0 /\ m0RHi = 0 /\ m0RResp = "OKAY"
    /\ m0ExpLo = 0 /\ m0ExpHi = 0
    /\ m1Op = "IDLE" /\ m1Addr = "NONE" /\ m1WData = 0 /\ m1AwSent = FALSE /\ m1WSent = FALSE
    /\ m1BValid = FALSE /\ m1BResp = "OKAY"
    /\ m1RValid = FALSE /\ m1RData = 0 /\ m1RResp = "OKAY" /\ m1ExpData = 0
    /\ xbWState = "IDLE" /\ xbWTarget = "NONE" /\ xbAwCap = FALSE /\ xbWCap = FALSE
    /\ xbAwDone = FALSE /\ xbWDone = FALSE /\ xbWAddr = "NONE" /\ xbWData = 0
    /\ xbRState = "IDLE" /\ xbRTarget = "NONE" /\ xbRAddr = "NONE" /\ xbRData = 0 /\ xbRResp = "OKAY"
    /\ brWState = "IDLE" /\ brAwCap = FALSE /\ brWCap = FALSE /\ brAwDone = FALSE /\ brWDone = FALSE
    /\ brWAddr = "NONE" /\ brWData = 0 /\ brBValid = FALSE /\ brBResp = "OKAY"
    /\ brRState = "IDLE" /\ brRAddr = "NONE" /\ brRValid = FALSE /\ brRData = 0 /\ brRResp = "OKAY"
    /\ arbWLast = "M1" /\ arbRLast = "M1"
    /\ rtWState = "IDLE" /\ rtWOwner = "NONE" /\ rtWTarget = "NONE" /\ rtWId = 0
    /\ rtWLo = 0 /\ rtWHi = 0 /\ rtStrbLo = FALSE /\ rtStrbHi = FALSE
    /\ rtRState = "IDLE" /\ rtROwner = "NONE" /\ rtRTarget = "NONE" /\ rtRId = 0 /\ rtRAddr = "NONE"
    /\ sBValid = [s \in Slaves |-> FALSE]
    /\ sBId    = [s \in Slaves |-> 0]
    /\ sBResp  = [s \in Slaves |-> "OKAY"]
    /\ sRValid = [s \in Slaves |-> FALSE]
    /\ sRId    = [s \in Slaves |-> 0]
    /\ sRLo    = [s \in Slaves |-> 0]
    /\ sRHi    = [s \in Slaves |-> 0]
    /\ sRResp  = [s \in Slaves |-> "OKAY"]
    /\ memSharedLo = 0 /\ memSharedHi = 0 /\ memDistLo = 0 /\ memDistHi = 0 /\ memLocal = 0
    /\ shadowSharedLo = 0 /\ shadowSharedHi = 0 /\ shadowDistLo = 0 /\ shadowDistHi = 0 /\ shadowLocal = 0

\* ---------------------------------------------------------------------------
\* Master 0 (64-bit AXI4) issue & completion
\* ---------------------------------------------------------------------------

M0IssueWrite ==
    /\ m0Op = "IDLE"
    /\ \E a \in M0Addrs, id \in M0Ids, d \in DataVals :
        /\ (a = "UNMAPPED" => d = 0)
        /\ m0Op' = "WR"
        /\ m0Addr' = a
        /\ m0Id' = id
        /\ m0WLo' = IF a \in {"SHARED_HI", "UNMAPPED"} THEN 0 ELSE d
        /\ m0WHi' = IF a \in {"SHARED_LO", "UNMAPPED"} THEN 0 ELSE IF a = "SHARED_BOTH" THEN 1 - d ELSE d
        /\ m0AwSent' = FALSE
        /\ m0WSent' = FALSE
    /\ UNCHANGED <<
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

M0IssueRead ==
    /\ m0Op = "IDLE"
    /\ \E a \in M0Addrs, id \in M0Ids :
        /\ m0Op' = "RD"
        /\ m0Addr' = a
        /\ m0Id' = id
        /\ m0AwSent' = FALSE
        /\ m0WSent' = FALSE
    /\ UNCHANGED <<
        m0WLo, m0WHi, m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

M0RetireB ==
    /\ m0Op = "WR"
    /\ m0BValid
    /\ m0Op' = "IDLE" /\ m0Addr' = "NONE" /\ m0Id' = 0 /\ m0WLo' = 0 /\ m0WHi' = 0
    /\ m0AwSent' = FALSE /\ m0WSent' = FALSE
    /\ m0BValid' = FALSE /\ m0BId' = 0 /\ m0BResp' = "OKAY"
    /\ UNCHANGED <<
        m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

M0RetireR ==
    /\ m0Op = "RD"
    /\ m0RValid
    /\ m0Op' = "IDLE" /\ m0Addr' = "NONE" /\ m0Id' = 0 /\ m0AwSent' = FALSE /\ m0WSent' = FALSE
    /\ m0RValid' = FALSE /\ m0RId' = 0 /\ m0RLo' = 0 /\ m0RHi' = 0 /\ m0RResp' = "OKAY"
    /\ m0ExpLo' = 0 /\ m0ExpHi' = 0
    /\ UNCHANGED <<
        m0WLo, m0WHi, m0BValid, m0BId, m0BResp,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

\* ---------------------------------------------------------------------------
\* Master 1 (32-bit AXI4-Lite -> DitDahAxiLiteXbar32) issue, AW/W order, retire
\* ---------------------------------------------------------------------------

M1IssueWrite ==
    /\ m1Op = "IDLE"
    /\ \E a \in M1Addrs, d \in DataVals :
        /\ (a = "UNMAPPED" => d = 0)
        /\ m1Op' = "WR"
        /\ m1Addr' = a
        /\ m1WData' = d
        /\ m1AwSent' = FALSE
        /\ m1WSent' = FALSE
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

M1IssueRead ==
    /\ m1Op = "IDLE"
    /\ \E a \in M1Addrs :
        /\ m1Op' = "RD"
        /\ m1Addr' = a
        /\ m1AwSent' = FALSE
        /\ m1WSent' = FALSE
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1WData, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

\* Xbar32 accepts M1 AW independently (AW-before-W or after W)
XbarAcceptAW ==
    /\ m1Op = "WR" /\ ~m1AwSent
    /\ xbWState = "IDLE" /\ ~xbAwCap
    /\ (BUG_MODE # "W_BEFORE_AW_DEADLOCK" \/ ~xbWCap)
    /\ m1AwSent' = TRUE
    /\ xbWAddr' = m1Addr
    /\ IF xbWCap THEN
           LET t == DecodeXbar(m1Addr) IN
           /\ xbWTarget' = t
           /\ xbAwCap' = FALSE /\ xbWCap' = FALSE
           /\ xbAwDone' = FALSE /\ xbWDone' = FALSE
           /\ xbWState' = IF t = "ERR" THEN "ERR_B" ELSE "ISSUE"
       ELSE
           /\ xbAwCap' = TRUE
           /\ UNCHANGED <<xbWTarget, xbWCap, xbAwDone, xbWDone, xbWState>>
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWData, xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

\* Xbar32 accepts M1 W independently (W-before-AW or after AW)
XbarAcceptW ==
    /\ m1Op = "WR" /\ ~m1WSent
    /\ xbWState = "IDLE" /\ ~xbWCap
    /\ m1WSent' = TRUE
    /\ xbWData' = m1WData
    /\ IF xbAwCap THEN
           LET t == DecodeXbar(xbWAddr) IN
           /\ xbWTarget' = t
           /\ xbAwCap' = FALSE /\ xbWCap' = FALSE
           /\ xbAwDone' = FALSE /\ xbWDone' = FALSE
           /\ xbWState' = IF t = "ERR" THEN "ERR_B" ELSE "ISSUE"
       ELSE
           /\ xbWCap' = TRUE
           /\ UNCHANGED <<xbWTarget, xbAwCap, xbAwDone, xbWDone, xbWState>>
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWAddr, xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

\* Xbar32 completes local 32-bit SRAM write (bypasses L2A + A1Router)
\* shadowLocal is updated directly from M1's issued request (independent of xbWData)
XbarLocalWriteCommit ==
    /\ xbWState = "ISSUE" /\ xbWTarget = "LOCAL"
    /\ memLocal' = xbWData
    /\ shadowLocal' = IF m1Addr = "LOCAL" THEN m1WData ELSE shadowLocal
    /\ xbWState' = "WAIT_B"
    /\ xbAwDone' = TRUE /\ xbWDone' = TRUE
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWTarget, xbAwCap, xbWCap, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi
       >>

\* Xbar32 forwards AW to DitDahAxiLiteToAxi4Bridge (independent of W)
XbarFwdBridgeAW ==
    /\ xbWState = "ISSUE" /\ xbWTarget = "BRIDGE" /\ ~xbAwDone
    /\ brWState = "IDLE" /\ ~brAwCap
    /\ xbAwDone' = TRUE
    /\ xbWState' = IF xbWDone THEN "WAIT_B" ELSE "ISSUE"
    /\ brWAddr' = xbWAddr
    /\ IF brWCap THEN
           /\ brAwCap' = FALSE /\ brWCap' = FALSE
           /\ brAwDone' = FALSE /\ brWDone' = FALSE
           /\ brWState' = "ISSUE"
       ELSE
           /\ brAwCap' = TRUE
           /\ UNCHANGED <<brWCap, brAwDone, brWDone, brWState>>
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWTarget, xbAwCap, xbWCap, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

\* Xbar32 forwards W to DitDahAxiLiteToAxi4Bridge (independent of AW)
XbarFwdBridgeW ==
    /\ xbWState = "ISSUE" /\ xbWTarget = "BRIDGE" /\ ~xbWDone
    /\ brWState = "IDLE" /\ ~brWCap
    /\ xbWDone' = TRUE
    /\ xbWState' = IF xbAwDone THEN "WAIT_B" ELSE "ISSUE"
    /\ brWData' = xbWData
    /\ IF brAwCap THEN
           /\ brAwCap' = FALSE /\ brWCap' = FALSE
           /\ brAwDone' = FALSE /\ brWDone' = FALSE
           /\ brWState' = "ISSUE"
       ELSE
           /\ brWCap' = TRUE
           /\ UNCHANGED <<brAwCap, brAwDone, brWDone, brWState>>
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWAddr, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

\* Xbar32 returns B response (LOCAL, BRIDGE, or ERR_B DECERR) to M1
XbarReturnB ==
    /\ ~m1BValid
    /\ \/ /\ xbWState = "ERR_B"
          /\ m1BValid' = TRUE /\ m1BResp' = "DECERR"
          /\ UNCHANGED <<brWState, brWAddr, brWData, brBValid, brBResp>>
       \/ /\ xbWState = "WAIT_B" /\ xbWTarget = "LOCAL"
          /\ m1BValid' = TRUE /\ m1BResp' = "OKAY"
          /\ UNCHANGED <<brWState, brWAddr, brWData, brBValid, brBResp>>
       \/ /\ xbWState = "WAIT_B" /\ xbWTarget = "BRIDGE" /\ brWState = "WAIT_B" /\ brBValid
          /\ m1BValid' = TRUE /\ m1BResp' = brBResp
          /\ brWState' = "IDLE" /\ brWAddr' = "NONE" /\ brWData' = 0
          /\ brBValid' = FALSE /\ brBResp' = "OKAY"
    /\ xbWState' = "IDLE" /\ xbWTarget' = "NONE" /\ xbWAddr' = "NONE" /\ xbWData' = 0
    /\ xbAwDone' = FALSE /\ xbWDone' = FALSE
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1RValid, m1RData, m1RResp, m1ExpData,
        xbAwCap, xbWCap, xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brAwCap, brWCap, brAwDone, brWDone,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

M1RetireB ==
    /\ m1Op = "WR" /\ m1BValid
    /\ m1Op' = "IDLE" /\ m1Addr' = "NONE" /\ m1WData' = 0 /\ m1AwSent' = FALSE /\ m1WSent' = FALSE
    /\ m1BValid' = FALSE /\ m1BResp' = "OKAY"
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

\* ---------------------------------------------------------------------------
\* Xbar32 + L2ABridge Read Path for M1
\* ---------------------------------------------------------------------------

XbarAcceptAR ==
    /\ m1Op = "RD" /\ ~m1AwSent
    /\ xbRState = "IDLE"
    /\ LET t == DecodeXbar(m1Addr) IN
       /\ m1AwSent' = TRUE
       /\ xbRAddr' = m1Addr
       /\ xbRTarget' = t
       /\ xbRState' = IF t = "ERR" THEN "ERR_R" ELSE "ISSUE"
       /\ IF t = "ERR" THEN
              /\ m1ExpData' = 0
              /\ xbRData' = 0 /\ xbRResp' = "DECERR"
          ELSE UNCHANGED <<m1ExpData, xbRData, xbRResp>>
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

XbarLocalReadExec ==
    /\ xbRState = "ISSUE" /\ xbRTarget = "LOCAL"
    /\ xbRState' = "WAIT_R"
    /\ xbRData' = memLocal
    /\ xbRResp' = "OKAY"
    /\ m1ExpData' = shadowLocal
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRTarget, xbRAddr,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

XbarFwdBridgeAR ==
    /\ xbRState = "ISSUE" /\ xbRTarget = "BRIDGE"
    /\ brRState = "IDLE"
    /\ xbRState' = "WAIT_R"
    /\ brRState' = "ISSUE"
    /\ brRAddr' = xbRAddr
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

XbarReturnR ==
    /\ ~m1RValid
    /\ \/ /\ xbRState = "ERR_R"
          /\ m1RValid' = TRUE /\ m1RData' = 0 /\ m1RResp' = "DECERR"
          /\ UNCHANGED <<brRState, brRAddr, brRValid, brRData, brRResp>>
       \/ /\ xbRState = "WAIT_R" /\ xbRTarget = "LOCAL"
          /\ m1RValid' = TRUE /\ m1RData' = xbRData /\ m1RResp' = xbRResp
          /\ UNCHANGED <<brRState, brRAddr, brRValid, brRData, brRResp>>
       \/ /\ xbRState = "WAIT_R" /\ xbRTarget = "BRIDGE" /\ brRState = "WAIT_R" /\ brRValid
          /\ m1RValid' = TRUE /\ m1RData' = brRData /\ m1RResp' = brRResp
          /\ brRState' = "IDLE" /\ brRAddr' = "NONE" /\ brRValid' = FALSE
          /\ brRData' = 0 /\ brRResp' = "OKAY"
    /\ xbRState' = "IDLE" /\ xbRTarget' = "NONE" /\ xbRAddr' = "NONE"
    /\ xbRData' = 0 /\ xbRResp' = "OKAY"
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

M1RetireR ==
    /\ m1Op = "RD" /\ m1RValid
    /\ m1Op' = "IDLE" /\ m1Addr' = "NONE" /\ m1AwSent' = FALSE /\ m1WSent' = FALSE
    /\ m1RValid' = FALSE /\ m1RData' = 0 /\ m1RResp' = "OKAY" /\ m1ExpData' = 0
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1WData, m1BValid, m1BResp,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

\* ---------------------------------------------------------------------------
\* 2:1 AXI4 Arbiter + DitDahA1SocAxiRouter Write Path
\* ---------------------------------------------------------------------------

M0WReq == (m0Op = "WR" /\ ~m0AwSent)
M1WReq == (brWState = "ISSUE" /\ ~brAwDone)

RouterAcceptAW_M0 ==
    /\ rtWState = "IDLE"
    /\ M0WReq
    /\ (~M1WReq \/ arbWLast = "M1")
    /\ LET t == DecodeRouter(m0Addr) IN
       /\ m0AwSent' = TRUE
       /\ arbWLast' = "M0"
       /\ rtWOwner' = "M0"
       /\ rtWTarget' = t
       /\ rtWId' = m0Id
       /\ rtWState' = IF t = "ERR" THEN "W_FWD" ELSE "AW_FWD"
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbRLast, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

RouterAcceptAW_M1 ==
    /\ rtWState = "IDLE"
    /\ M1WReq
    /\ (~M0WReq \/ arbWLast = "M0")
    /\ LET t == DecodeRouter(brWAddr) IN
       /\ brAwDone' = TRUE
       /\ arbWLast' = "M1"
       /\ rtWOwner' = "M1"
       /\ rtWTarget' = t
       /\ rtWId' = 0
       /\ rtWState' = IF t = "ERR" THEN "W_FWD" ELSE "AW_FWD"
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbRLast, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

RouterFwdSlaveAW ==
    /\ rtWState = "AW_FWD"
    /\ rtWTarget \in Slaves
    /\ ~sBValid[rtWTarget]
    /\ rtWState' = "W_FWD"
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

RouterExecW_M0 ==
    /\ rtWState = "W_FWD" /\ rtWOwner = "M0" /\ ~m0WSent
    /\ LET sLo == (m0Addr \in {"SHARED_LO", "SHARED_BOTH", "MEM"})
           sHi == (m0Addr \in {"SHARED_HI", "SHARED_BOTH", "MEM"})
           m0IsShared == (m0Addr \in {"SHARED_LO", "SHARED_HI", "SHARED_BOTH"})
           m0IsMem    == (m0Addr = "MEM")
           m0UpdLo    == (m0Addr \in {"SHARED_LO", "SHARED_BOTH"})
           m0UpdHi    == (m0Addr \in {"SHARED_HI", "SHARED_BOTH"})
       IN
       /\ m0WSent' = TRUE
       /\ rtWLo' = m0WLo /\ rtWHi' = m0WHi
       /\ rtStrbLo' = sLo /\ rtStrbHi' = sHi
       /\ rtWState' = "WAIT_B"
       \* Master-driven reference shadow updated strictly from M0 issued request
       /\ shadowSharedLo' = IF m0IsShared /\ m0UpdLo THEN m0WLo ELSE shadowSharedLo
       /\ shadowSharedHi' = IF m0IsShared /\ m0UpdHi THEN m0WHi ELSE shadowSharedHi
       /\ shadowDistLo'   = IF m0IsMem THEN m0WLo ELSE shadowDistLo
       /\ shadowDistHi'   = IF m0IsMem THEN m0WHi ELSE shadowDistHi
       /\ IF rtWTarget = "SHARED" THEN
              /\ memSharedLo' = IF sLo THEN m0WLo ELSE memSharedLo
              /\ memSharedHi' = IF sHi THEN m0WHi ELSE memSharedHi
              /\ sBValid' = [sBValid EXCEPT !["SHARED"] = TRUE]
              /\ sBId'    = [sBId    EXCEPT !["SHARED"] = rtWId]
              /\ sBResp'  = [sBResp  EXCEPT !["SHARED"] = "OKAY"]
              /\ UNCHANGED <<memDistLo, memDistHi>>
          ELSE IF rtWTarget = "MEM" THEN
              /\ memDistLo' = m0WLo /\ memDistHi' = m0WHi
              /\ sBValid' = [sBValid EXCEPT !["MEM"] = TRUE]
              /\ sBId'    = [sBId    EXCEPT !["MEM"] = rtWId]
              /\ sBResp'  = [sBResp  EXCEPT !["MEM"] = "OKAY"]
              /\ UNCHANGED <<memSharedLo, memSharedHi>>
          ELSE
              \* Unmapped write drains W beat without touching any slave
              /\ UNCHANGED <<memSharedLo, memSharedHi, memDistLo, memDistHi,
                             sBValid, sBId, sBResp>>
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast, rtWOwner, rtWTarget, rtWId,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sRValid, sRId, sRLo, sRHi, sRResp, memLocal, shadowLocal
       >>

\* L2ABridge 32-to-64 narrow lane mapping into Router W channel
\* shadowShared* is updated strictly from M1's original issued (m1Addr, m1WData)
RouterExecW_M1 ==
    /\ rtWState = "W_FWD" /\ rtWOwner = "M1"
    /\ brWState = "ISSUE" /\ brAwDone /\ ~brWDone
    /\ LET hiLane == (brWAddr = "SHARED_HI")
           wLo    == IF hiLane THEN 0 ELSE brWData
           wHi    == IF hiLane THEN brWData ELSE 0
           sLo    == ~hiLane
           sHi    == hiLane
       IN
       /\ brWDone' = TRUE
       /\ brWState' = "WAIT_B"
       /\ rtWLo' = wLo /\ rtWHi' = wHi
       /\ rtStrbLo' = sLo /\ rtStrbHi' = sHi
       /\ rtWState' = "WAIT_B"
       /\ memSharedLo' = IF sLo THEN wLo ELSE memSharedLo
       /\ memSharedHi' = IF sHi THEN wHi ELSE memSharedHi
       /\ shadowSharedLo' = IF m1Addr = "SHARED_LO" THEN m1WData ELSE shadowSharedLo
       /\ shadowSharedHi' = IF m1Addr = "SHARED_HI" THEN m1WData ELSE shadowSharedHi
       /\ sBValid' = [sBValid EXCEPT !["SHARED"] = TRUE]
       /\ sBId'    = [sBId    EXCEPT !["SHARED"] = rtWId]
       /\ sBResp'  = [sBResp  EXCEPT !["SHARED"] = "OKAY"]
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brAwCap, brWCap, brAwDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast, rtWOwner, rtWTarget, rtWId,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sRValid, sRId, sRLo, sRHi, sRResp,
        memDistLo, memDistHi, memLocal, shadowDistLo, shadowDistHi, shadowLocal
       >>

RouterReturnB ==
    /\ rtWState = "WAIT_B"
    /\ IF rtWTarget = "ERR" THEN TRUE ELSE sBValid[rtWTarget]
    /\ LET resp == IF rtWTarget = "ERR" THEN "DECERR" ELSE sBResp[rtWTarget]
           bid  == IF rtWTarget = "ERR" THEN rtWId    ELSE sBId[rtWTarget]
           dst  == IF BUG_MODE = "MISROUTE_RESP" /\ rtWOwner = "M1" THEN "M0" ELSE rtWOwner
       IN
       /\ IF dst = "M0" THEN
              /\ ~m0BValid
              /\ m0BValid' = TRUE /\ m0BId' = bid /\ m0BResp' = resp
              /\ UNCHANGED <<brBValid, brBResp>>
          ELSE
              /\ ~brBValid
              /\ brBValid' = TRUE /\ brBResp' = resp
              /\ UNCHANGED <<m0BValid, m0BId, m0BResp>>
       /\ IF rtWTarget \in Slaves THEN
              /\ sBValid' = [sBValid EXCEPT ![rtWTarget] = FALSE]
              /\ sBId'    = [sBId    EXCEPT ![rtWTarget] = 0]
              /\ sBResp'  = [sBResp  EXCEPT ![rtWTarget] = "OKAY"]
          ELSE UNCHANGED <<sBValid, sBId, sBResp>>
    /\ rtWState' = "IDLE" /\ rtWOwner' = "NONE" /\ rtWTarget' = "NONE" /\ rtWId' = 0
    /\ rtWLo' = 0 /\ rtWHi' = 0 /\ rtStrbLo' = FALSE /\ rtStrbHi' = FALSE
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtRState, rtROwner, rtRTarget, rtRId, rtRAddr,
        sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

\* ---------------------------------------------------------------------------
\* 2:1 AXI4 Arbiter + DitDahA1SocAxiRouter Read Path (concurrent with Writes)
\* ---------------------------------------------------------------------------

M0RReq == (m0Op = "RD" /\ ~m0AwSent)
M1RReq == (brRState = "ISSUE")

RouterAcceptAR_M0 ==
    /\ rtRState = "IDLE"
    /\ M0RReq
    /\ (~M1RReq \/ arbRLast = "M1")
    /\ LET t == DecodeRouter(m0Addr) IN
       /\ m0AwSent' = TRUE
       /\ arbRLast' = "M0"
       /\ rtROwner' = "M0"
       /\ rtRTarget' = t
       /\ rtRId' = m0Id
       /\ rtRAddr' = m0Addr
       /\ rtRState' = IF t = "ERR" THEN "WAIT_R" ELSE "AR_FWD"
       /\ IF t = "ERR" THEN
              /\ m0ExpLo' = 0 /\ m0ExpHi' = 0
          ELSE UNCHANGED <<m0ExpLo, m0ExpHi>>
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

RouterAcceptAR_M1 ==
    /\ rtRState = "IDLE"
    /\ M1RReq
    /\ (~M0RReq \/ arbRLast = "M0")
    /\ LET t == DecodeRouter(brRAddr) IN
       /\ brRState' = "WAIT_R"
       /\ arbRLast' = "M1"
       /\ rtROwner' = "M1"
       /\ rtRTarget' = t
       /\ rtRId' = 0
       /\ rtRAddr' = brRAddr
       /\ rtRState' = IF t = "ERR" THEN "WAIT_R" ELSE "AR_FWD"
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRAddr, brRValid, brRData, brRResp,
        arbWLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        sBValid, sBId, sBResp, sRValid, sRId, sRLo, sRHi, sRResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

RouterFwdSlaveAR ==
    /\ rtRState = "AR_FWD"
    /\ rtRTarget \in Slaves
    /\ ~sRValid[rtRTarget]
    /\ rtRState' = "WAIT_R"
    /\ LET lo == IF rtRTarget = "SHARED" THEN memSharedLo ELSE memDistLo
           hi == IF rtRTarget = "SHARED" THEN memSharedHi ELSE memDistHi
       IN
       /\ sRValid' = [sRValid EXCEPT ![rtRTarget] = TRUE]
       /\ sRId'    = [sRId    EXCEPT ![rtRTarget] = rtRId]
       /\ sRLo'    = [sRLo    EXCEPT ![rtRTarget] = lo]
       /\ sRHi'    = [sRHi    EXCEPT ![rtRTarget] = hi]
       /\ sRResp'  = [sRResp  EXCEPT ![rtRTarget] = "OKAY"]
       /\ IF rtROwner = "M0" THEN
              /\ m0ExpLo' = IF m0Addr = "MEM" THEN shadowDistLo ELSE shadowSharedLo
              /\ m0ExpHi' = IF m0Addr = "MEM" THEN shadowDistHi ELSE shadowSharedHi
              /\ UNCHANGED m1ExpData
          ELSE
              /\ m1ExpData' = IF m1Addr = "SHARED_HI" THEN shadowSharedHi ELSE shadowSharedLo
              /\ UNCHANGED <<m0ExpLo, m0ExpHi>>
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0RValid, m0RId, m0RLo, m0RHi, m0RResp,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr, brRValid, brRData, brRResp,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        rtROwner, rtRTarget, rtRId, rtRAddr,
        sBValid, sBId, sBResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

RouterReturnR ==
    /\ rtRState = "WAIT_R"
    /\ IF rtRTarget = "ERR" THEN TRUE ELSE sRValid[rtRTarget]
    /\ LET resp == IF rtRTarget = "ERR" THEN "DECERR" ELSE sRResp[rtRTarget]
           rid  == IF rtRTarget = "ERR" THEN rtRId    ELSE sRId[rtRTarget]
           lo   == IF rtRTarget = "ERR" THEN 0        ELSE sRLo[rtRTarget]
           hi   == IF rtRTarget = "ERR" THEN 0        ELSE sRHi[rtRTarget]
       IN
       /\ IF rtROwner = "M0" THEN
              /\ ~m0RValid
              /\ m0RValid' = TRUE /\ m0RId' = rid /\ m0RLo' = lo /\ m0RHi' = hi /\ m0RResp' = resp
              /\ UNCHANGED <<brRValid, brRData, brRResp>>
          ELSE
              /\ ~brRValid
              /\ brRValid' = TRUE
              /\ brRData' = IF brRAddr = "SHARED_HI" THEN hi ELSE lo
              /\ brRResp' = resp
              /\ UNCHANGED <<m0RValid, m0RId, m0RLo, m0RHi, m0RResp>>
       /\ IF rtRTarget \in Slaves THEN
              /\ sRValid' = [sRValid EXCEPT ![rtRTarget] = FALSE]
              /\ sRId'    = [sRId    EXCEPT ![rtRTarget] = 0]
              /\ sRLo'    = [sRLo    EXCEPT ![rtRTarget] = 0]
              /\ sRHi'    = [sRHi    EXCEPT ![rtRTarget] = 0]
              /\ sRResp'  = [sRResp  EXCEPT ![rtRTarget] = "OKAY"]
          ELSE UNCHANGED <<sRValid, sRId, sRLo, sRHi, sRResp>>
    /\ rtRState' = "IDLE" /\ rtROwner' = "NONE" /\ rtRTarget' = "NONE" /\ rtRId' = 0 /\ rtRAddr' = "NONE"
    /\ UNCHANGED <<
        m0Op, m0Addr, m0Id, m0WLo, m0WHi, m0AwSent, m0WSent,
        m0BValid, m0BId, m0BResp, m0ExpLo, m0ExpHi,
        m1Op, m1Addr, m1WData, m1AwSent, m1WSent, m1BValid, m1BResp, m1RValid, m1RData, m1RResp, m1ExpData,
        xbWState, xbWTarget, xbAwCap, xbWCap, xbAwDone, xbWDone, xbWAddr, xbWData,
        xbRState, xbRTarget, xbRAddr, xbRData, xbRResp,
        brWState, brAwCap, brWCap, brAwDone, brWDone, brWAddr, brWData, brBValid, brBResp,
        brRState, brRAddr,
        arbWLast, arbRLast,
        rtWState, rtWOwner, rtWTarget, rtWId, rtWLo, rtWHi, rtStrbLo, rtStrbHi,
        sBValid, sBId, sBResp,
        memSharedLo, memSharedHi, memDistLo, memDistHi, memLocal,
        shadowSharedLo, shadowSharedHi, shadowDistLo, shadowDistHi, shadowLocal
       >>

\* ---------------------------------------------------------------------------
\* Next-State Relation & Fairness
\* ---------------------------------------------------------------------------

M0PathProgress ==
    \/ M0RetireB
    \/ M0RetireR
    \/ RouterAcceptAW_M0
    \/ RouterExecW_M0
    \/ RouterAcceptAR_M0

M1PathProgress ==
    \/ XbarAcceptAW
    \/ XbarAcceptW
    \/ XbarLocalWriteCommit
    \/ XbarFwdBridgeAW
    \/ XbarFwdBridgeW
    \/ XbarReturnB
    \/ M1RetireB
    \/ XbarAcceptAR
    \/ XbarLocalReadExec
    \/ XbarFwdBridgeAR
    \/ XbarReturnR
    \/ M1RetireR
    \/ RouterAcceptAW_M1
    \/ RouterExecW_M1
    \/ RouterAcceptAR_M1

RouterWProgress ==
    \/ RouterFwdSlaveAW
    \/ RouterReturnB

RouterRProgress ==
    \/ RouterFwdSlaveAR
    \/ RouterReturnR

ProgressNext ==
    \/ M0PathProgress
    \/ M1PathProgress
    \/ RouterWProgress
    \/ RouterRProgress

Next ==
    \/ M0IssueWrite
    \/ M0IssueRead
    \/ M1IssueWrite
    \/ M1IssueRead
    \/ ProgressNext

Spec ==
    /\ Init
    /\ [][Next]_vars
    /\ WF_vars(M0PathProgress)
    /\ WF_vars(M1PathProgress)
    /\ WF_vars(RouterWProgress)
    /\ WF_vars(RouterRProgress)

\* ---------------------------------------------------------------------------
\* Safety & Liveness Properties
\* ---------------------------------------------------------------------------

NoOrphanResponse ==
    /\ (m0BValid => m0Op = "WR")
    /\ (m0RValid => m0Op = "RD")
    /\ (m1BValid => m1Op = "WR")
    /\ (m1RValid => m1Op = "RD")
    /\ (brBValid => (m1Op = "WR" /\ xbWTarget = "BRIDGE"))
    /\ (brRValid => (m1Op = "RD" /\ xbRTarget = "BRIDGE"))
    /\ (\A s \in Slaves : sBValid[s] => (rtWState = "WAIT_B" /\ rtWTarget = s /\ rtWOwner # "NONE"))
    /\ (\A s \in Slaves : sRValid[s] => (rtRState = "WAIT_R" /\ rtRTarget = s /\ rtROwner # "NONE"))

ResponseRoutingExact ==
    /\ (m0BValid => (m0BId = m0Id /\ m0BResp = ExpectedResp("M0", m0Addr)))
    /\ (m0RValid => (m0RId = m0Id /\ m0RResp = ExpectedResp("M0", m0Addr)))
    /\ (m1BValid => (m1BResp = ExpectedResp("M1", m1Addr)))
    /\ (m1RValid => (m1RResp = ExpectedResp("M1", m1Addr)))
    /\ (rtWTarget = "ERR" => (\A s \in Slaves : ~sBValid[s]))
    /\ (rtRTarget = "ERR" => (\A s \in Slaves : ~sRValid[s]))
    /\ (xbWTarget = "ERR" => brWState = "IDLE")
    /\ (xbRTarget = "ERR" => brRState = "IDLE")

DataIntegrity ==
    /\ memSharedLo = shadowSharedLo
    /\ memSharedHi = shadowSharedHi
    /\ memDistLo   = shadowDistLo
    /\ memDistHi   = shadowDistHi
    /\ memLocal    = shadowLocal
    \* L2A bridge always zeroes inactive 32-bit lane strobe when writing via router
    /\ ((rtWState = "WAIT_B" /\ rtWOwner = "M1") => (rtStrbLo # rtStrbHi))
    \* Returned read payloads match linearized byte-lane shadow memory (or 0 on DECERR)
    /\ (m0RValid => (m0RLo = m0ExpLo /\ m0RHi = m0ExpHi))
    /\ ((m0RValid /\ m0RResp = "DECERR") => (m0RLo = 0 /\ m0RHi = 0))
    /\ (m1RValid => (m1RData = m1ExpData))
    /\ ((m1RValid /\ m1RResp = "DECERR") => (m1RData = 0))

\* Liveness: every issued write or read by either master eventually completes
AllRequestsComplete ==
    /\ ((m0Op = "WR") ~> (m0Op = "IDLE"))
    /\ ((m0Op = "RD") ~> (m0Op = "IDLE"))
    /\ ((m1Op = "WR") ~> (m1Op = "IDLE"))
    /\ ((m1Op = "RD") ~> (m1Op = "IDLE"))

====
