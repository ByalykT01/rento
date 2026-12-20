---- MODULE ReservationCalendar ----
EXTENDS Naturals, FiniteSets
CONSTANTS RecheckPrice, ProtectAccepted, ExcludeOverlap
Renters == {"A", "B"}
VARIABLES price, published, quoted, status, rows, blocked, elapsed, staleSale
vars == <<price, published, quoted, status, rows, blocked, elapsed, staleSale>>

\* Two quotes for overlapping nights. A row is the calendar exclusion lock.
Init ==
    /\ price = 1 /\ published = TRUE /\ blocked = FALSE /\ staleSale = FALSE
    /\ quoted = [r \in Renters |-> 0] /\ status = [r \in Renters |-> "new"]
    /\ rows = {} /\ elapsed = {}
Quote(r) ==
    /\ published /\ status[r] = "new" /\ ~blocked /\ rows = {}
    /\ quoted' = [quoted EXCEPT ![r] = price]
    /\ UNCHANGED <<price, published, status, rows, blocked, elapsed, staleSale>>
Hold(r) ==
    /\ published /\ quoted[r] # 0 /\ status[r] = "new"
    /\ (~ExcludeOverlap \/ (rows = {} /\ ~blocked))
    /\ (~RecheckPrice \/ quoted[r] = price)
    /\ rows' = rows \cup {r} /\ status' = [status EXCEPT ![r] = "held"]
    /\ staleSale' = (staleSale \/ quoted[r] # price)
    /\ UNCHANGED <<price, published, quoted, blocked, elapsed>>
Advance(r) ==
    /\ r \in rows
    /\ CASE status[r] = "held" ->
               published /\ r \notin elapsed /\ status' = [status EXCEPT ![r] = "pending"]
         [] status[r] = "pending" -> status' = [status EXCEPT ![r] = "confirmed"]
         [] OTHER -> FALSE
    /\ UNCHANGED <<price, published, quoted, rows, blocked, elapsed, staleSale>>
Release(r) ==
    /\ r \in rows
    /\ (status[r] = "confirmed" \/ (r \in elapsed /\ (~ProtectAccepted \/ status[r] = "held")))
    /\ rows' = rows \ {r}
    /\ status' = IF status[r] = "confirmed" THEN [status EXCEPT ![r] = "cancelled"] ELSE status
    /\ UNCHANGED <<price, published, quoted, blocked, elapsed, staleSale>>
Next ==
    \/ \E r \in Renters : Quote(r) \/ Hold(r) \/ Advance(r) \/ Release(r)
        \/ (status[r] \in {"held","pending"} /\ elapsed' = elapsed \cup {r}
            /\ UNCHANGED <<price, published, quoted, status, rows, blocked, staleSale>>)
    \/ (rows = {} /\ blocked' = ~blocked
        /\ UNCHANGED <<price, published, quoted, status, rows, elapsed, staleSale>>)
    \/ (price' = 3 - price /\ UNCHANGED <<published, quoted, status, rows, blocked, elapsed, staleSale>>)
    \/ (published' = ~published /\ UNCHANGED <<price, quoted, status, rows, blocked, elapsed, staleSale>>)
Spec == Init /\ [][Next]_vars
Exclusive == Cardinality(rows) <= 1 /\ (blocked => rows = {})
Protected == \A r \in Renters : status[r] \in {"pending","confirmed"} => r \in rows
CurrentQuote == ~staleSale
====
