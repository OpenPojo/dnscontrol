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

package com.openpojo.dns.routing;

import java.util.Collection;
import java.util.Collections;

import org.xbill.DNS.Resolver;

/**
 * @author oshoukry
 */
public interface RoutingTable {
  String DOT = ".";

  Resolver getResolverFor(String name);

  /**
   * Every resolver this table routes to, so settings such as the timeout can reach all of them. Defaults to none for
   * tables written before 1.1.0: implementations should override it, or their routes keep dnsjava's timeout whatever
   * {@code dnscontrol.timeout.ms} or {@code setTimeout} says. Must not return null or throw: it is called while a
   * timeout or a routing table is being set, and a failure there fails that call.
   */
  default Collection<Resolver> resolvers() {
    return Collections.emptyList();
  }
}
