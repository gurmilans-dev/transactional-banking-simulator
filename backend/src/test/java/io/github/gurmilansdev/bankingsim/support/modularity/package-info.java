/**
 * Test fixture, not production code: a miniature system of three application modules
 * ({@code platform}, {@code audit}, {@code ledger}) that breaks the module rules on purpose.
 * {@code ModularityTest} analyses it to prove that the architecture check rejects what it must
 * reject, and accepts what it must accept.
 *
 * <ul>
 *   <li>Allowed: {@code ledger.TransferService} uses the API of {@code audit} and the named
 *       interface {@code platform :: web}, both declared in {@code ledger}'s allowed dependencies.</li>
 *   <li>Forbidden: {@code ledger.InternalShortcut} uses {@code platform.internal}, which is not a
 *       named interface.</li>
 *   <li>Forbidden: {@code audit.TransferAuditor} uses {@code ledger}, which {@code audit} does not
 *       declare; with the allowed {@code ledger -> audit} it also closes a cycle.</li>
 * </ul>
 *
 * <p>It lives among the test classes, so the production model ({@code ApplicationModules.of(
 * BankingSimulatorApplication.class)}, which skips test classes) never sees it, and none of its types is
 * a Spring bean.
 */
package io.github.gurmilansdev.bankingsim.support.modularity;
