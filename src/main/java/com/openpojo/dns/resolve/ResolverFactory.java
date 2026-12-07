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
import java.util.ArrayList;
import java.util.Collection;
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
   * Each server gives up after {@link ExtendedResolver#DEFAULT_RESOLVER_TIMEOUT}, well inside the query's own timeout,
   * so a server that never answers leaves time for the next one. Without it every server keeps dnsjava's 10 s default,
   * the same as the query's, and a silent first server fails the lookup.
   */
  public static ExtendedResolver extendedResolverFor(Collection<String> servers) throws UnknownHostException {
    List<Resolver> resolvers = new ArrayList<>();
    for (String server : servers) {
      SimpleResolver resolver = new SimpleResolver(parse(server));
      resolver.setTimeout(ExtendedResolver.DEFAULT_RESOLVER_TIMEOUT);
      resolvers.add(resolver);
    }
    return new ExtendedResolver(resolvers);
  }

  private ResolverFactory() { }
}
