/** Fixture module: may use the API of {@code audit} and the named interfaces of {@code platform}. */
@ApplicationModule(allowedDependencies = { "audit", "platform :: *" })
package com.flowbank.support.modularity.ledger;

import org.springframework.modulith.ApplicationModule;
