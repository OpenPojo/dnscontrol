/*
 * Copyright (c) 2018-2026 Osman Shoukry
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

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.xbill.DNS.ExtendedResolver;
import org.xbill.DNS.Resolver;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

class ResolverFactoryTest {

  @Test
  void eachServerGivesUpBeforeTheQueryDoesSoTheNextServerGetsATurn() throws Exception {
    ExtendedResolver resolver = ResolverFactory.extendedResolverFor(List.of("192.0.2.1", "192.0.2.2:5353"));

    assertThat(resolver.getResolvers().length, is(2));
    for (Resolver server : resolver.getResolvers())
      assertThat(server.getTimeout(), is(ExtendedResolver.DEFAULT_RESOLVER_TIMEOUT));
    assertThat(resolver.getTimeout(), is(ExtendedResolver.DEFAULT_TIMEOUT));
  }

  @Test
  void everyServerOfALongerRouteGetsATurnWithinTheDefaultQueryTimeout() throws Exception {
    ExtendedResolver resolver = ResolverFactory.extendedResolverFor(List.of("192.0.2.1", "192.0.2.2", "192.0.2.3"));

    for (Resolver server : resolver.getResolvers())
      assertThat(server.getTimeout(), is(ExtendedResolver.DEFAULT_TIMEOUT.dividedBy(3)));
    assertThat(resolver.getTimeout(), is(ExtendedResolver.DEFAULT_TIMEOUT));
  }

  @Test
  void noServerGetsLessThanASecondSoASlowPrimaryIsNotCutOff() throws Exception {
    ExtendedResolver resolver = ResolverFactory.extendedResolverFor(List.of("192.0.2.1", "192.0.2.2", "192.0.2.3"));

    ResolverFactory.applyQueryTimeout(resolver, Duration.ofMillis(1000));

    for (Resolver server : resolver.getResolvers())
      assertThat(server.getTimeout(), is(Duration.ofSeconds(1)));
  }

  @Test
  void aTimeoutShorterThanASecondGoesWholeToEachServer() throws Exception {
    ExtendedResolver resolver = ResolverFactory.extendedResolverFor(List.of("192.0.2.1", "192.0.2.2"));

    ResolverFactory.applyQueryTimeout(resolver, Duration.ofMillis(500));

    for (Resolver server : resolver.getResolvers())
      assertThat(server.getTimeout(), is(Duration.ofMillis(500)));
  }

  @Test
  void aLongTimeoutGetsEnoughTriesToUseAllOfIt() throws Exception {
    ExtendedResolver resolver = ResolverFactory.extendedResolverFor(List.of("192.0.2.1"));

    ResolverFactory.applyQueryTimeout(resolver, Duration.ofSeconds(30));

    assertThat(resolver.getResolvers()[0].getTimeout(), is(Duration.ofSeconds(5)));
    assertThat(resolver.getRetries(), is(6));
  }

  @Test
  void aTimeoutThatThreeTriesAlreadyCoverKeepsDnsjavasThreeTries() throws Exception {
    ExtendedResolver resolver = ResolverFactory.extendedResolverFor(List.of("192.0.2.1"));
    ResolverFactory.applyQueryTimeout(resolver, Duration.ofSeconds(30));

    ResolverFactory.applyQueryTimeout(resolver, Duration.ofSeconds(10));

    assertThat(resolver.getRetries(), is(3));
  }

  @Test
  void eachRoundOfTriesCoversEveryServerOfTheRoute() throws Exception {
    ExtendedResolver resolver = ResolverFactory.extendedResolverFor(List.of("192.0.2.1", "192.0.2.2"));

    ResolverFactory.applyQueryTimeout(resolver, Duration.ofSeconds(60));

    assertThat(resolver.getRetries(), is(6));
  }
}
