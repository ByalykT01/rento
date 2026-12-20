---- MODULE PaymentCheckout ----
EXTENDS Naturals, TLC

CONSTANTS ClearVoidLink, FixVoidLink, FixNotificationRace, RecoverAtLimit

(* A single held stay and one competing renter for the same dates.
   Each branch of Run represents an atomic local transaction or provider action.
   Expiry and delivery are nondeterministic; provider calls can lose their response. *)
(* --algorithm Checkout
variables
    booking = "HELD",
    inventory = "renter",
    published = TRUE,
    expired = FALSE,
    operation = "CREATE",
    order = "NONE",
    checkoutLink = FALSE,
    notified = FALSE,
    retryWindowElapsed = FALSE,
    lookupMissed = FALSE,
    review = FALSE,
    limitReview = FALSE,
    collections = 0;

define
    Eligible == booking = "HELD" /\ inventory = "renter" /\ published /\ ~expired
    CheckoutVisible == checkoutLink /\ Eligible /\ ~review /\ ~limitReview
                       /\ (~FixVoidLink \/ operation # "VOID")
    TypeOK ==
        /\ booking \in {"HELD", "CAPTURE_PENDING", "CONFIRMED", "PAYMENT_FAILED"}
        /\ inventory \in {"none", "renter", "competitor"}
        /\ operation \in {"CREATE", "CHECK", "CAPTURE", "VOID", "DONE"}
        /\ order \in {"NONE", "UNPAID", "AUTHORIZED", "CAPTURED", "VOIDED"}
        /\ collections \in 0..1
        /\ \A flag \in {published, expired, checkoutLink, notified,
                          retryWindowElapsed, lookupMissed, review, limitReview}: flag \in BOOLEAN
    ProtectedInventory == booking \in {"CAPTURE_PENDING", "CONFIRMED"} => inventory = "renter"
    PaidConfirmation == booking = "CONFIRMED" => order = "CAPTURED" /\ collections = 1
    CaptureRequiresAcceptance == order = "CAPTURED" => booking \in {"CAPTURE_PENDING", "CONFIRMED"}
    NoCheckoutDuringVoid == operation = "VOID" => ~CheckoutVisible
    NotificationRetained == notified => ~review
    CreationResumable == notified => ~limitReview
    VoidErasesLink == operation = "VOID" => ~checkoutLink
end define;

begin
Run:
    while TRUE do
        either
            \* Owner changes publication between worker transactions.
            published := ~published;
        or
            await ~expired;
            expired := TRUE;
        or
            await expired /\ booking = "HELD" /\ inventory = "renter";
            inventory := "none";
        or
            await inventory = "none";
            inventory := "competitor";
        or
            \* Provider creates exactly one order for the stable external reference.
            await operation = "CREATE" /\ order = "NONE" /\ ~review /\ ~limitReview /\ ~retryWindowElapsed;
            order := "UNPAID";
        or
            \* Successful create response publishes the hosted link.
            await operation = "CREATE" /\ order = "UNPAID" /\ ~review /\ ~limitReview /\ Eligible;
            operation := "CHECK";
            checkoutLink := TRUE;
            lookupMissed := FALSE;
        or
            \* Lost response recovery, including a signed callback or duplicate create.
            await operation = "CREATE" /\ order = "UNPAID" /\ ~review /\ ~limitReview
                  /\ (notified \/ ~retryWindowElapsed);
            operation := "VOID";
            checkoutLink := FALSE;
            lookupMissed := FALSE;
        or
            await order # "NONE" /\ ~notified;
            notified := TRUE;
            review := FALSE;
            if RecoverAtLimit then limitReview := FALSE; end if;
        or
            \* Collapse the consecutive create failures into the last failed call.
            await operation = "CREATE" /\ order = "UNPAID" /\ ~review /\ ~limitReview
                  /\ ~retryWindowElapsed /\ ~notified;
            lookupMissed := TRUE;
        or
            await lookupMissed /\ ~retryWindowElapsed;
            lookupMissed := FALSE;
            if ~RecoverAtLimit \/ ~notified then limitReview := TRUE; end if;
        or
            await ~retryWindowElapsed;
            retryWindowElapsed := TRUE;
        or
            \* Worker reads the notification table before its review transaction.
            await operation = "CREATE" /\ retryWindowElapsed /\ ~notified /\ ~review /\ ~limitReview /\ ~lookupMissed;
            lookupMissed := TRUE;
        or
            await operation = "CREATE" /\ lookupMissed /\ retryWindowElapsed /\ ~review /\ ~limitReview;
            lookupMissed := FALSE;
            if ~FixNotificationRace \/ ~notified then
                review := TRUE;
            end if;
        or
            \* A renter may still have the provider page open after link removal.
            await order = "UNPAID" /\ operation \in {"CHECK", "VOID"};
            order := "AUTHORIZED";
        or
            await operation = "CHECK" /\ ~Eligible;
            operation := "VOID";
            if ClearVoidLink then
                checkoutLink := FALSE;
            end if;
        or
            await operation = "CHECK" /\ order = "AUTHORIZED" /\ Eligible;
            booking := "CAPTURE_PENDING";
            operation := "CAPTURE";
            checkoutLink := FALSE;
        or
            \* External capture can succeed before the worker records a response.
            await operation = "CAPTURE" /\ order = "AUTHORIZED";
            order := "CAPTURED";
            collections := collections + 1;
        or
            \* Reconciliation retrieves the already captured order, even after expiry.
            await operation = "CAPTURE" /\ order = "CAPTURED";
            booking := "CONFIRMED";
            operation := "DONE";
        or
            await operation = "VOID" /\ order \in {"UNPAID", "AUTHORIZED"};
            order := "VOIDED";
        or
            await operation = "VOID" /\ order = "VOIDED";
            booking := "PAYMENT_FAILED";
            if inventory = "renter" then
                inventory := "none";
            end if;
            checkoutLink := FALSE;
            operation := "DONE";
        end either;
    end while;
end algorithm; *)
\* BEGIN TRANSLATION
\* END TRANSLATION

\* Assume the worker eventually runs and provider reads eventually succeed.
\* Fairness applies only to continuously enabled reconciliation steps.
Reconcile == Next /\ operation' # operation
FairSpec == Spec /\ WF_vars(Reconcile)
OrderRecovered == (operation = "CREATE" /\ notified) ~> (operation # "CREATE")
CaptureRecorded == (order = "CAPTURED") ~> (booking = "CONFIRMED")
VoidRecorded == (order = "VOIDED") ~> (booking = "PAYMENT_FAILED")
====
