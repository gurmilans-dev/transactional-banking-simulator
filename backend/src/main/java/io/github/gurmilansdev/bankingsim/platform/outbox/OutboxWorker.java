package io.github.gurmilansdev.bankingsim.platform.outbox;

/**
 * The worker that delivers the events of the outbox (ADR-0007, DI-21). The application runs it on a
 * schedule; this interface is for what needs it at a precise moment: a test, or a job that rebuilds
 * what a handler maintains.
 */
public interface OutboxWorker {

    /**
     * Delivers what is due now, one delivery per transaction, until nothing is left that can be
     * delivered. Returns the number of deliveries completed. Safe to call from several threads and
     * instances at once: a delivery is taken by one of them only.
     */
    int drain();

    /**
     * Stops the deliveries of one handler for the rest of the caller's transaction, after waiting for
     * the one in progress, if any (DI-27). The worker skips that handler meanwhile, without counting
     * attempts, and resumes when the transaction ends. For a job that deletes and recomputes what the
     * handler maintains: nothing the handler writes can slip in between.
     *
     * @throws org.springframework.transaction.IllegalTransactionStateException without an active transaction
     */
    void pauseHandlerForThisTransaction(String handlerName);
}
