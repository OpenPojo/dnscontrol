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
   * between its servers, so a server that never answers leaves the next one a turn, but no server waits longer than
   * {@link ExtendedResolver#DEFAULT_RESOLVER_TIMEOUT}.
   */
  public static void applyQueryTimeout(Resolver resolver, Duration timeout) {
    resolver.setTimeout(timeout);
    if (resolver instanceof ExtendedResolver extendedResolver) {
      Resolver[] servers = extendedResolver.getResolvers();
      for (Resolver server : servers)
        server.setTimeout(Collections.min(List.of(timeout.dividedBy(servers.length), ExtendedResolver.DEFAULT_RESOLVER_TIMEOUT)));
    }
  }

  private ResolverFactory() { }
}
