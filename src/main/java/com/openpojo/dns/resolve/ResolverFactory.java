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

import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import org.xbill.DNS.ExtendedResolver;
import org.xbill.DNS.Resolver;
import org.xbill.DNS.SimpleResolver;

import static com.openpojo.dns.config.utils.ServerAddressParser.parse;

/**
 * Builds the dnsjava resolver for a list of configured servers, honouring an explicit port on each entry.
 */
public final class ResolverFactory {
  /** The least a server is given, so a primary that is slow but answering is not cut off for a shorter share. */
  static final Duration MIN_SERVER_SHARE = Duration.ofSeconds(1);
  /** dnsjava's own default; more are given when that many tries of every server would end before the timeout. */
  static final int DNSJAVA_TRIES_PER_SERVER = 3;

  /**
   * One resolver per server, sharing the default 10 s query timeout as {@link #applyQueryTimeout} does: each server
   * gets an equal share of it, at most {@link ExtendedResolver#DEFAULT_RESOLVER_TIMEOUT}. Without that every server
   * keeps dnsjava's 10 s default, the same as the query's, and a silent first server fails the lookup.
   */
  public static ExtendedResolver extendedResolverFor(Collection<String> servers) throws UnknownHostException {
    List<Resolver> resolvers = new ArrayList<>();
    for (String server : servers)
      resolvers.add(new SimpleResolver(parse(server)));
    ExtendedResolver resolver = new ExtendedResolver(resolvers);
    applyQueryTimeout(resolver, ExtendedResolver.DEFAULT_TIMEOUT);
    return resolver;
  }

  /**
   * Sets how long a lookup on {@code resolver} may take. For an {@link ExtendedResolver} that time is shared out
   * between its servers, so a server that never answers leaves the next one a turn; each gets at least a second (a
   * short timeout may then reach only the first servers) and at most {@link ExtendedResolver#DEFAULT_RESOLVER_TIMEOUT}.
   */
  static void applyQueryTimeout(Resolver resolver, Duration timeout) {
    resolver.setTimeout(timeout);
    if (resolver instanceof ExtendedResolver extendedResolver && extendedResolver.getResolvers().length > 0) {
      Resolver[] servers = extendedResolver.getResolvers();
      Duration share = serverShare(timeout, servers.length);
      for (Resolver server : servers)
        server.setTimeout(share);
      long roundsToFillTheTimeout = Math.ceilDiv(timeout.toNanos(), share.toNanos() * servers.length);
      extendedResolver.setRetries((int) Math.max(DNSJAVA_TRIES_PER_SERVER, roundsToFillTheTimeout));
    }
  }

  /** An equal part of the timeout, but at least a second (or the whole timeout, if shorter) and at most 5 s. */
  private static Duration serverShare(Duration timeout, int servers) {
    Duration floor = Collections.min(List.of(MIN_SERVER_SHARE, timeout));
    Duration equalShare = Collections.min(List.of(timeout.dividedBy(servers), ExtendedResolver.DEFAULT_RESOLVER_TIMEOUT));
    return Collections.max(List.of(floor, equalShare));
  }

  private ResolverFactory() { }
}
