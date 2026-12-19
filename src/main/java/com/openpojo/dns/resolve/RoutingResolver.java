/*
 * Copyright (c) 2018-2018 Osman Shoukry
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied.
 *
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.openpojo.dns.resolve;

import java.io.IOException;
import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.openpojo.dns.routing.RoutingTable;
import org.xbill.DNS.ExtendedResolver;
import org.xbill.DNS.Message;
import org.xbill.DNS.Name;
import org.xbill.DNS.Resolver;

import static com.openpojo.dns.resolve.ResolverFactory.applyQueryTimeout;

/**
 * @author oshoukry
 */
public class RoutingResolver extends UnimplementedResolver {
  private static final Logger LOGGER = Logger.getLogger(RoutingResolver.class.getName());
  /** The longest timeout accepted; dnsjava works out deadlines in nanoseconds, which overflow far above this. */
  public static final Duration MAX_TIMEOUT = Duration.ofHours(1);

  /** Whether {@link #setTimeout(Duration)} takes this timeout: more than zero and at most {@link #MAX_TIMEOUT}. */
  public static boolean isAcceptedTimeout(Duration timeout) {
    return timeout.isPositive() && timeout.compareTo(MAX_TIMEOUT) <= 0;
  }

  private final AtomicReference<RoutingTable> safeAccessRoutingTable = new AtomicReference<>();
  /** Guarded by this; set and applied together with the routing table so neither call can miss the other. */
  private Duration configuredTimeout;
  private final Resolver defaultSystemResolver;

  public RoutingResolver(Resolver defaultSystemResolver) {
    this.defaultSystemResolver = defaultSystemResolver;
  }

  public synchronized void setRoutingTable(RoutingTable routingTable) {
    if (configuredTimeout != null) {
      Collection<Resolver> routes = routesOf(routingTable);
      warnIfTheTimeoutCannotReach(routingTable, configuredTimeout);
      applyTimeout(routes, configuredTimeout);
    }
    safeAccessRoutingTable.set(routingTable);
  }

  public RoutingTable getRoutingTable() {
    return safeAccessRoutingTable.get();
  }

  @Override
  public synchronized void setTimeout(Duration timeout) {
    Objects.requireNonNull(timeout, "timeout");
    if (!isAcceptedTimeout(timeout))
      throw new IllegalArgumentException("timeout must be positive and at most " + MAX_TIMEOUT + ", was " + timeout);
    RoutingTable routingTable = safeAccessRoutingTable.get();
    Collection<Resolver> routes = routesOf(routingTable);
    applyQueryTimeout(defaultSystemResolver, timeout);
    configuredTimeout = timeout;
    warnIfTheTimeoutCannotReach(routingTable, timeout);
    applyTimeout(routes, timeout);
    publishTimeoutChange();
  }

  /**
   * Forgets a timeout set through {@link #setTimeout(Duration)}. The default route, and the routes that got that
   * timeout, go back to dnsjava's 10 s; a routing table set afterwards keeps whatever timeouts it was built with. If no
   * timeout was set, nothing changes.
   */
  public synchronized void clearTimeout() {
    if (configuredTimeout == null)
      return;
    Collection<Resolver> routes = routesOf(safeAccessRoutingTable.get());
    configuredTimeout = null;
    applyQueryTimeout(defaultSystemResolver, ExtendedResolver.DEFAULT_TIMEOUT);
    applyTimeout(routes, ExtendedResolver.DEFAULT_TIMEOUT);
    publishTimeoutChange();
  }

  /** Synchronized like the setters, so another thread sees the timeout they last set. */
  @Override
  public synchronized Duration getTimeout() {
    return defaultSystemResolver.getTimeout();
  }

  /** The table's resolvers, read before anything changes so that a table breaking its contract leaves all as it was. */
  private static Collection<Resolver> routesOf(RoutingTable routingTable) {
    if (routingTable == null)
      return Collections.emptyList();
    return Objects.requireNonNull(routingTable.resolvers(),
        () -> routingTable.getClass().getName() + ".resolvers() returned null");
  }

  private static void warnIfTheTimeoutCannotReach(RoutingTable routingTable, Duration timeout) {
    if (routingTable != null && listsNoResolvers(routingTable))
      LOGGER.warning("Routing table [" + routingTable.getClass().getName() + "] lists no resolvers; its routes keep "
          + "their own timeouts instead of " + timeout + " (override RoutingTable.resolvers() to change that)");
  }

  /** Each route on its own: one that cannot take a timeout keeps its own and is logged, and the rest still get it. */
  private static void applyTimeout(Collection<Resolver> routes, Duration timeout) {
    for (Resolver resolver : routes) {
      try {
        applyQueryTimeout(resolver, timeout);
      } catch (RuntimeException e) {
        LOGGER.log(Level.WARNING, "Route resolver [" + resolver.getClass().getName()
            + "] does not take a timeout; it keeps its own", e);
      }
    }
  }

  /**
   * dnsjava's timeout fields are not volatile, and send() takes no lock; every lookup starts by reading the table, so
   * writing it again makes the new timeouts visible to the first try of lookups that start afterwards. dnsjava moves on
   * to the next server from a callback on its own thread, which may still use the old share for that one lookup.
   */
  private void publishTimeoutChange() {
    safeAccessRoutingTable.set(safeAccessRoutingTable.get());
  }

  /** Whether the table still has the default {@link RoutingTable#resolvers()}, as tables written for 1.0.x do. */
  private static boolean listsNoResolvers(RoutingTable routingTable) {
    try {
      return routingTable.getClass().getMethod("resolvers").getDeclaringClass() == RoutingTable.class;
    } catch (NoSuchMethodException e) {
      throw new IllegalStateException("RoutingTable.resolvers() is part of the interface", e);
    }
  }

  @Override
  public Message send(Message query) throws IOException {
    Resolver resolverToUse = null;

    final RoutingTable routingTable = safeAccessRoutingTable.get();
    if (routingTable != null) {
      Name name = query.getQuestion().getName();
      resolverToUse = routingTable.getResolverFor(name.toString());
    }

    if (resolverToUse == null)
      resolverToUse = defaultSystemResolver;

    return resolverToUse.send(query);
  }
}
