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

import java.net.InetAddress;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.LogRecord;

import com.openpojo.dns.DnsControl;
import com.openpojo.dns.cache.CacheControl;
import com.openpojo.dns.routing.RoutingTable;
import com.openpojo.dns.routing.impl.OptimizedRoutingTable;
import com.openpojo.dns.routing.impl.RoutingTableBuilder;
import com.openpojo.dns.testing.FakeDnsServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.xbill.DNS.ARecord;
import org.xbill.DNS.DClass;
import org.xbill.DNS.ExtendedResolver;
import org.xbill.DNS.Lookup;
import org.xbill.DNS.Message;
import org.xbill.DNS.Name;
import org.xbill.DNS.Record;
import org.xbill.DNS.Resolver;
import org.xbill.DNS.Section;
import org.xbill.DNS.SimpleResolver;
import org.xbill.DNS.Type;

import static com.openpojo.dns.cache.utils.VerificationHelper.verifyCacheIsEmpty;
import static com.openpojo.dns.routing.RoutingTable.DOT;
import static com.openpojo.dns.routing.utils.DomainUtils.toDnsDomain;
import static com.openpojo.dns.testing.CapturedLogs.capturingLogsOf;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RoutingResolverTest {
  private static final String ROUTED_DOMAIN = "a.test.";
  private static final Name ROUTED_HOST = name("host." + ROUTED_DOMAIN);
  private static final Name OTHER_HOST = name("host.other.test.");

  private final List<String> implementedMethods = Arrays.asList("setRoutingTable", "getRoutingTable", "send", "setTimeout", "getTimeout", "clearTimeout", "isAcceptedTimeout");

  private FakeDnsServer defaultServer;
  private FakeDnsServer routedServer;
  private InetAddress routedAddress;
  private InetAddress defaultAddress;

  @BeforeEach
  void startServers() throws Exception {
    defaultServer = FakeDnsServer.start();
    routedServer = FakeDnsServer.start();
    routedAddress = InetAddress.getByName("10.1.0.1");
    defaultAddress = InetAddress.getByName("10.2.0.1");
    routedServer.addRecord(new ARecord(ROUTED_HOST, DClass.IN, 300, routedAddress));
    defaultServer.addRecord(new ARecord(ROUTED_HOST, DClass.IN, 300, defaultAddress));
    defaultServer.addRecord(new ARecord(OTHER_HOST, DClass.IN, 300, defaultAddress));
    Lookup.refreshDefault();
  }

  @AfterEach
  void stopServers() {
    Lookup.refreshDefault();
    routedServer.close();
    defaultServer.close();
  }

  @Test
  void shouldHoldTheRoutingTableItIsGiven() throws Exception {
    RoutingResolver routingResolver = new RoutingResolver(resolverFor(defaultServer));
    assertThat(routingResolver.getRoutingTable(), nullValue());

    RoutingTable routingTable = RoutingTableBuilder.create().build();
    routingResolver.setRoutingTable(routingTable);

    assertThat(routingResolver.getRoutingTable(), sameInstance(routingTable));
  }

  @Test
  void shouldUseTheDefaultResolverWhenNoRoutingTableIsSet() throws Exception {
    RoutingResolver routingResolver = new RoutingResolver(resolverFor(defaultServer));

    Message response = routingResolver.send(queryFor(ROUTED_HOST));

    assertThat(answeredAddress(response), is(defaultAddress));
    assertThat(defaultServer.queries(), contains(question(ROUTED_HOST)));
    assertThat(routedServer.queries(), empty());
  }

  @Test
  void shouldSendQueriesForARoutedDomainToThatDomainsResolver() throws Exception {
    RoutingResolver routingResolver = new RoutingResolver(resolverFor(defaultServer));
    routingResolver.setRoutingTable(tableRouting(ROUTED_DOMAIN, routedServer, defaultServer));

    Message response = routingResolver.send(queryFor(ROUTED_HOST));

    assertThat(answeredAddress(response), is(routedAddress));
    assertThat(routedServer.queries(), contains(question(ROUTED_HOST)));
    assertThat(defaultServer.queries(), empty());
  }

  @Test
  void shouldSendQueriesOutsideRoutedDomainsToTheDefaultRoute() throws Exception {
    RoutingResolver routingResolver = new RoutingResolver(resolverFor(defaultServer));
    routingResolver.setRoutingTable(tableRouting(ROUTED_DOMAIN, routedServer, defaultServer));

    Message response = routingResolver.send(queryFor(OTHER_HOST));

    assertThat(answeredAddress(response), is(defaultAddress));
    assertThat(defaultServer.queries(), contains(question(OTHER_HOST)));
    assertThat(routedServer.queries(), empty());
  }

  @Test
  void shouldAnswerFromCacheUntilTheCacheIsReset() throws Exception {
    DnsControl.getInstance().setRoutingTable(tableRouting(ROUTED_DOMAIN, routedServer, defaultServer));
    DnsControl.getInstance().registerRoutingResolver();
    verifyCacheIsEmpty();

    new Lookup(ROUTED_HOST, Type.A).run();
    new Lookup(ROUTED_HOST, Type.A).run();
    assertThat(routedServer.queries().size(), is(1));

    CacheControl.resetCache();
    verifyCacheIsEmpty();

    new Lookup(ROUTED_HOST, Type.A).run();
    assertThat(routedServer.queries().size(), is(2));
  }

  @Test
  void shouldApplyTheTimeoutToTheDefaultResolver() {
    ExtendedResolver defaultResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);

    routingResolver.setTimeout(Duration.ofMillis(1500));

    assertThat(defaultResolver.getTimeout(), is(Duration.ofMillis(1500)));
  }

  @Test
  void shouldApplyTheTimeoutToEveryRouteInTheRoutingTable() {
    ExtendedResolver routeResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(new ExtendedResolver(List.of()));
    routingResolver.setRoutingTable(new OptimizedRoutingTable(Map.of(ROUTED_DOMAIN, routeResolver)));

    routingResolver.setTimeout(Duration.ofMillis(1500));

    assertThat(routeResolver.getTimeout(), is(Duration.ofMillis(1500)));
  }

  @Test
  void shouldApplyAnEarlierTimeoutToARoutingTableSetLater() {
    ExtendedResolver routeResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(new ExtendedResolver(List.of()));
    routingResolver.setTimeout(Duration.ofMillis(1500));

    routingResolver.setRoutingTable(new OptimizedRoutingTable(Map.of(ROUTED_DOMAIN, routeResolver)));

    assertThat(routeResolver.getTimeout(), is(Duration.ofMillis(1500)));
  }

  @Test
  void shouldAcceptATimeoutWhenARouteIsSuppressed() {
    ExtendedResolver routeResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(new ExtendedResolver(List.of()));
    routingResolver.setRoutingTable(new OptimizedRoutingTable(Map.of(
        ROUTED_DOMAIN, new NoOpResolver(),
        "other.test.", routeResolver)));

    routingResolver.setTimeout(Duration.ofMillis(1500));

    assertThat(routeResolver.getTimeout(), is(Duration.ofMillis(1500)));
  }

  @Test
  @SuppressWarnings("deprecation")
  void shouldApplyATimeoutGivenThroughTheDeprecatedOverloads() {
    ExtendedResolver defaultResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);

    routingResolver.setTimeout(2);
    assertThat(defaultResolver.getTimeout(), is(Duration.ofSeconds(2)));

    routingResolver.setTimeout(1, 500);
    assertThat(defaultResolver.getTimeout(), is(Duration.ofMillis(1500)));
  }

  @Test
  void shouldReportTheTimeoutOfTheDefaultResolver() {
    ExtendedResolver defaultResolver = new ExtendedResolver(List.of());
    defaultResolver.setTimeout(Duration.ofMillis(2500));
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);
    assertThat(routingResolver.getTimeout(), is(Duration.ofMillis(2500)));

    routingResolver.setTimeout(Duration.ofMillis(1500));

    assertThat(routingResolver.getTimeout(), is(Duration.ofMillis(1500)));
  }

  @Test
  void shouldStillApplyTheTimeoutWithARoutingTableThatListsNoResolvers() {
    ExtendedResolver defaultResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);
    RoutingTable tableWrittenBefore110 = name -> null;
    routingResolver.setRoutingTable(tableWrittenBefore110);

    List<LogRecord> logs = capturingLogsOf(RoutingResolver.class, () -> routingResolver.setTimeout(Duration.ofMillis(1500)));

    assertThat(defaultResolver.getTimeout(), is(Duration.ofMillis(1500)));
    assertThat(logs, hasSize(1));
    assertThat(logs.get(0).getLevel(), is(Level.WARNING));
    assertThat(logs.get(0).getMessage(), containsString("lists no resolvers"));
  }

  @Test
  void shouldNotWarnAboutATableThatListsItsResolversButHasNoRoutes() {
    RoutingResolver routingResolver = new RoutingResolver(new ExtendedResolver(List.of()));
    routingResolver.setTimeout(Duration.ofMillis(1500));

    List<LogRecord> logs = capturingLogsOf(RoutingResolver.class,
        () -> routingResolver.setRoutingTable(RoutingTableBuilder.create().build()));

    assertThat(logs, empty());
  }

  @Test
  void shouldNotWarnAboutATableThatListsNoResolversWhenTheTimeoutIsCleared() {
    RoutingResolver routingResolver = new RoutingResolver(new ExtendedResolver(List.of()));
    RoutingTable tableWrittenBefore110 = name -> null;
    routingResolver.setRoutingTable(tableWrittenBefore110);
    routingResolver.setTimeout(Duration.ofMillis(1500));

    List<LogRecord> logs = capturingLogsOf(RoutingResolver.class, routingResolver::clearTimeout);

    assertThat(logs, empty());
  }

  @Test
  void shouldWarnAboutATableThatListsNoResolversWhenItIsSetAfterTheTimeout() {
    RoutingResolver routingResolver = new RoutingResolver(new ExtendedResolver(List.of()));
    routingResolver.setTimeout(Duration.ofMillis(1500));
    RoutingTable tableWrittenBefore110 = name -> null;

    List<LogRecord> logs = capturingLogsOf(RoutingResolver.class, () -> routingResolver.setRoutingTable(tableWrittenBefore110));

    assertThat(logs, hasSize(1));
    assertThat(logs.get(0).getMessage(), containsString("lists no resolvers"));
  }

  @Test
  void shouldChangeNothingWhenTheRoutingTableCannotListItsResolvers() {
    ExtendedResolver defaultResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);
    routingResolver.setRoutingTable(tableWhoseResolvers(() -> { throw new IllegalStateException("broken table"); }));

    assertThrows(IllegalStateException.class, () -> routingResolver.setTimeout(Duration.ofMillis(1500)));

    assertThat(defaultResolver.getTimeout(), is(ExtendedResolver.DEFAULT_TIMEOUT));
    ExtendedResolver tunedRoute = new ExtendedResolver(List.of());
    tunedRoute.setTimeout(Duration.ofSeconds(7));
    routingResolver.setRoutingTable(new OptimizedRoutingTable(Map.of(ROUTED_DOMAIN, tunedRoute)));
    assertThat(tunedRoute.getTimeout(), is(Duration.ofSeconds(7)));
  }

  @Test
  void shouldChangeNothingAndSayWhyWhenTheRoutingTableListsNull() {
    ExtendedResolver defaultResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);
    routingResolver.setRoutingTable(tableWhoseResolvers(() -> null));

    NullPointerException thrown = assertThrows(NullPointerException.class,
        () -> routingResolver.setTimeout(Duration.ofMillis(1500)));

    assertThat(thrown.getMessage(), containsString("resolvers()"));
    assertThat(defaultResolver.getTimeout(), is(ExtendedResolver.DEFAULT_TIMEOUT));
  }

  private static RoutingTable tableWhoseResolvers(Supplier<Collection<Resolver>> resolvers) {
    return new RoutingTable() {
      @Override
      public Resolver getResolverFor(String name) {
        return null;
      }

      @Override
      public Collection<Resolver> resolvers() {
        return resolvers.get();
      }
    };
  }

  @Test
  void shouldNotWarnWhenNoTimeoutIsSetOnATableThatListsNoResolvers() {
    RoutingResolver routingResolver = new RoutingResolver(new ExtendedResolver(List.of()));
    RoutingTable tableWrittenBefore110 = name -> null;

    List<LogRecord> logs = capturingLogsOf(RoutingResolver.class, () -> routingResolver.setRoutingTable(tableWrittenBefore110));

    assertThat(logs, empty());
  }

  @Test
  void shouldRejectANullTimeoutAndKeepTheCurrentOne() {
    ExtendedResolver defaultResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);

    assertThrows(NullPointerException.class, () -> routingResolver.setTimeout((Duration) null));

    assertThat(defaultResolver.getTimeout(), is(ExtendedResolver.DEFAULT_TIMEOUT));
  }

  @ParameterizedTest
  @ValueSource(longs = { 0, -1 })
  void shouldRejectATimeoutThatIsNotPositiveAndKeepTheCurrentOne(long millis) {
    ExtendedResolver defaultResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);

    IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
        () -> routingResolver.setTimeout(Duration.ofMillis(millis)));

    assertThat(thrown.getMessage(), containsString("positive"));
    assertThat(defaultResolver.getTimeout(), is(ExtendedResolver.DEFAULT_TIMEOUT));
  }

  @Test
  void shouldSplitTheTimeoutBetweenTheServersOfEachRouteSoEveryServerGetsATurn() throws Exception {
    ExtendedResolver defaultResolver = ResolverFactory.extendedResolverFor(List.of("192.0.2.1", "192.0.2.2"));
    ExtendedResolver routeResolver = ResolverFactory.extendedResolverFor(List.of("192.0.2.3", "192.0.2.4"));
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);
    routingResolver.setRoutingTable(new OptimizedRoutingTable(Map.of(ROUTED_DOMAIN, routeResolver)));

    routingResolver.setTimeout(Duration.ofSeconds(2));

    for (ExtendedResolver route : List.of(defaultResolver, routeResolver)) {
      assertThat(route.getTimeout(), is(Duration.ofSeconds(2)));
      for (Resolver server : route.getResolvers())
        assertThat(server.getTimeout(), is(Duration.ofSeconds(1)));
    }
  }

  @Test
  void shouldNeverGiveAServerMoreThanDnsjavasPerServerTimeout() throws Exception {
    ExtendedResolver defaultResolver = ResolverFactory.extendedResolverFor(List.of("192.0.2.1", "192.0.2.2"));
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);

    routingResolver.setTimeout(Duration.ofSeconds(30));

    assertThat(defaultResolver.getTimeout(), is(Duration.ofSeconds(30)));
    for (Resolver server : defaultResolver.getResolvers())
      assertThat(server.getTimeout(), is(ExtendedResolver.DEFAULT_RESOLVER_TIMEOUT));
  }

  @Test
  void shouldRejectATimeoutLongerThanAnHourAndKeepTheCurrentOne() {
    ExtendedResolver defaultResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);

    IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
        () -> routingResolver.setTimeout(RoutingResolver.MAX_TIMEOUT.plusMillis(1)));

    assertThat(thrown.getMessage(), containsString("at most"));
    assertThat(defaultResolver.getTimeout(), is(ExtendedResolver.DEFAULT_TIMEOUT));
  }

  @Test
  void shouldAcceptATimeoutOfExactlyAnHour() {
    ExtendedResolver defaultResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);

    routingResolver.setTimeout(Duration.ofHours(1));

    assertThat(defaultResolver.getTimeout(), is(Duration.ofHours(1)));
  }

  @Test
  void shouldLeaveATableSetAfterTheTimeoutIsClearedWithItsOwnTimeouts() {
    ExtendedResolver defaultResolver = new ExtendedResolver(List.of());
    ExtendedResolver tunedRoute = new ExtendedResolver(List.of());
    tunedRoute.setTimeout(Duration.ofSeconds(7));
    RoutingResolver routingResolver = new RoutingResolver(defaultResolver);
    routingResolver.setTimeout(Duration.ofMillis(1500));

    routingResolver.clearTimeout();
    routingResolver.setRoutingTable(new OptimizedRoutingTable(Map.of(ROUTED_DOMAIN, tunedRoute)));

    assertThat(defaultResolver.getTimeout(), is(ExtendedResolver.DEFAULT_TIMEOUT));
    assertThat(tunedRoute.getTimeout(), is(Duration.ofSeconds(7)));
  }

  @Test
  void shouldReturnRoutesThatGotTheTimeoutToTheDefaultWhenItIsCleared() throws Exception {
    ExtendedResolver routeResolver = ResolverFactory.extendedResolverFor(List.of("192.0.2.3", "192.0.2.4"));
    RoutingResolver routingResolver = new RoutingResolver(new ExtendedResolver(List.of()));
    routingResolver.setRoutingTable(new OptimizedRoutingTable(Map.of(ROUTED_DOMAIN, routeResolver)));
    routingResolver.setTimeout(Duration.ofMillis(1500));

    routingResolver.clearTimeout();

    assertThat(routeResolver.getTimeout(), is(ExtendedResolver.DEFAULT_TIMEOUT));
    for (Resolver server : routeResolver.getResolvers())
      assertThat(server.getTimeout(), is(ExtendedResolver.DEFAULT_RESOLVER_TIMEOUT));
  }

  @Test
  void shouldLeaveTheRoutingTableAloneWhenNoTimeoutWasSet() {
    ExtendedResolver tunedRoute = new ExtendedResolver(List.of());
    tunedRoute.setTimeout(Duration.ofSeconds(7));
    RoutingResolver routingResolver = new RoutingResolver(new ExtendedResolver(List.of()));
    routingResolver.setRoutingTable(new OptimizedRoutingTable(Map.of(ROUTED_DOMAIN, tunedRoute)));

    routingResolver.clearTimeout();

    assertThat(tunedRoute.getTimeout(), is(Duration.ofSeconds(7)));
  }

  @Test
  void shouldLeaveTheDefaultRouteAloneWhenNoTimeoutWasSet() {
    ExtendedResolver tunedDefault = new ExtendedResolver(List.of());
    tunedDefault.setTimeout(Duration.ofSeconds(3));
    RoutingResolver routingResolver = new RoutingResolver(tunedDefault);

    routingResolver.clearTimeout();

    assertThat(tunedDefault.getTimeout(), is(Duration.ofSeconds(3)));
  }

  @Test
  void shouldGiveTheTimeoutToTheOtherRoutesAndWarnWhenARouteCannotTakeIt() {
    ExtendedResolver routeResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(new ExtendedResolver(List.of()));
    routingResolver.setRoutingTable(
        new OptimizedRoutingTable(Map.of(ROUTED_DOMAIN, new UnimplementedResolver(), "b.test.", routeResolver)));

    List<LogRecord> logs = capturingLogsOf(RoutingResolver.class, () -> routingResolver.setTimeout(Duration.ofMillis(1500)));

    assertThat(routeResolver.getTimeout(), is(Duration.ofMillis(1500)));
    assertThat(logs, hasSize(1));
    assertThat(logs.get(0).getLevel(), is(Level.WARNING));
    assertThat(logs.get(0).getMessage(), containsString(UnimplementedResolver.class.getName()));
  }

  @Test
  void shouldGiveTheTimeoutToTheOtherRoutesWhenARouteRefusesItWithAnyRuntimeException() {
    ExtendedResolver routeResolver = new ExtendedResolver(List.of());
    RoutingResolver routingResolver = new RoutingResolver(new ExtendedResolver(List.of()));
    routingResolver.setRoutingTable(
        new OptimizedRoutingTable(Map.of(ROUTED_DOMAIN, refusingTimeouts(), "b.test.", routeResolver)));

    List<LogRecord> logs = capturingLogsOf(RoutingResolver.class, () -> routingResolver.setTimeout(Duration.ofMillis(1500)));

    assertThat(routeResolver.getTimeout(), is(Duration.ofMillis(1500)));
    assertThat(logs, hasSize(1));
    assertThat(logs.get(0).getThrown(), instanceOf(UnsupportedOperationException.class));
  }

  @Test
  void shouldNotKeepATimeoutTheDefaultRouteRefused() {
    RoutingResolver routingResolver = new RoutingResolver(refusingTimeouts());
    assertThrows(UnsupportedOperationException.class, () -> routingResolver.setTimeout(Duration.ofMillis(1500)));
    ExtendedResolver tunedRoute = new ExtendedResolver(List.of());
    tunedRoute.setTimeout(Duration.ofSeconds(7));

    routingResolver.setRoutingTable(new OptimizedRoutingTable(Map.of(ROUTED_DOMAIN, tunedRoute)));

    assertThat(tunedRoute.getTimeout(), is(Duration.ofSeconds(7)));
  }

  private static Resolver refusingTimeouts() {
    return new UnimplementedResolver() {
      @Override
      public void setTimeout(Duration timeout) {
        throw new UnsupportedOperationException("this resolver has a fixed timeout");
      }
    };
  }

  @Test
  void shouldStillSetARoutingTableWithARouteThatCannotTakeTheTimeout() {
    RoutingResolver routingResolver = new RoutingResolver(new ExtendedResolver(List.of()));
    routingResolver.setTimeout(Duration.ofMillis(1500));
    RoutingTable table = new OptimizedRoutingTable(Map.of(ROUTED_DOMAIN, new UnimplementedResolver()));

    routingResolver.setRoutingTable(table);

    assertThat(routingResolver.getRoutingTable(), sameInstance(table));
  }

  @Test
  void shouldThrowUnImplementedOnAllMethods() {
    NotSupportedMethodsValidator.validateMethodsNotImplemented(RoutingResolver.class, implementedMethods);
  }

  private static RoutingTable tableRouting(String domain, FakeDnsServer domainServer, FakeDnsServer defaultServer) {
    Map<String, Resolver> compiledMap = new HashMap<>();
    compiledMap.put(toDnsDomain(DOT + domain), resolverFor(domainServer));
    compiledMap.put(DOT, resolverFor(defaultServer));
    return new OptimizedRoutingTable(compiledMap);
  }

  private static Resolver resolverFor(FakeDnsServer server) {
    return new SimpleResolver(server.address());
  }

  private static Message queryFor(Name host) {
    return Message.newQuery(question(host));
  }

  private static Record question(Name host) {
    return Record.newRecord(host, Type.A, DClass.IN);
  }

  private static InetAddress answeredAddress(Message response) {
    Record[] answers = response.getSectionArray(Section.ANSWER);
    assertThat(answers.length, is(1));
    assertThat(answers[0], instanceOf(ARecord.class));
    return ((ARecord) answers[0]).getAddress();
  }

  private static Name name(String value) {
    try {
      return Name.fromString(value);
    } catch (Exception e) {
      throw new IllegalArgumentException(value, e);
    }
  }
}
