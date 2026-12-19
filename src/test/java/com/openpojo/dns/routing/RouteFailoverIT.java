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
package com.openpojo.dns.routing;

import java.io.IOException;
import java.net.InetAddress;
import java.time.Duration;
import java.util.List;

import com.openpojo.dns.resolve.RoutingResolver;
import com.openpojo.dns.routing.impl.RoutingTableBuilder;
import com.openpojo.dns.testing.FakeDnsServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xbill.DNS.ARecord;
import org.xbill.DNS.DClass;
import org.xbill.DNS.Message;
import org.xbill.DNS.Name;
import org.xbill.DNS.Record;
import org.xbill.DNS.Section;
import org.xbill.DNS.SimpleResolver;
import org.xbill.DNS.Type;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.lessThan;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A route with two servers whose first is up but never answers: the lookup must still be answered by the second, and
 * a timeout set on the routing resolver bounds how long a silent route is waited on.
 * An integration test because it waits out a real per-server timeout (5 s), too slow to repeat under mutation testing.
 */
class RouteFailoverIT {
  private static final Name HOST = Name.fromConstantString("host.failover.test.");

  private FakeDnsServer silentServer;
  private FakeDnsServer answeringServer;

  @BeforeEach
  void startServers() throws Exception {
    silentServer = FakeDnsServer.startSilent();
    answeringServer = FakeDnsServer.start();
    answeringServer.addRecord(new ARecord(HOST, DClass.IN, 300, InetAddress.getByName("10.0.0.7")));
  }

  @AfterEach
  void stopServers() {
    silentServer.close();
    answeringServer.close();
  }

  @Test
  void aSilentFirstServerFailsOverToTheNext() throws Exception {
    RoutingTable table = RoutingTableBuilder.create()
        .with(".failover.test", List.of(silentServer.hostAndPort(), answeringServer.hostAndPort()))
        .build();
    RoutingResolver resolver = new RoutingResolver(new SimpleResolver(answeringServer.address()));
    resolver.setRoutingTable(table);

    Message response = resolver.send(Message.newQuery(Record.newRecord(HOST, Type.A, DClass.IN)));

    Record[] answers = response.getSectionArray(Section.ANSWER);
    assertThat(answers.length, is(1));
    assertThat(((ARecord) answers[0]).getAddress(), is(InetAddress.getByName("10.0.0.7")));
    assertThat(silentServer.queries(), contains(Record.newRecord(HOST, Type.A, DClass.IN)));
  }

  @Test
  void aTimeoutSetOnTheRoutingResolverBoundsTheWaitOnASilentRoute() throws Exception {
    RoutingTable table = RoutingTableBuilder.create()
        .with(".failover.test", List.of(silentServer.hostAndPort()))
        .build();
    RoutingResolver resolver = new RoutingResolver(new SimpleResolver(answeringServer.address()));
    resolver.setRoutingTable(table);
    resolver.setTimeout(Duration.ofSeconds(1));

    long start = System.nanoTime();
    assertThrows(IOException.class, () -> resolver.send(Message.newQuery(Record.newRecord(HOST, Type.A, DClass.IN))));
    Duration waited = Duration.ofNanos(System.nanoTime() - start);

    assertThat(silentServer.queries(), contains(Record.newRecord(HOST, Type.A, DClass.IN)));
    assertThat(waited, greaterThanOrEqualTo(Duration.ofMillis(900)));
    assertThat(waited, lessThan(Duration.ofSeconds(3)));
  }

  @Test
  void aShortTimeoutStillLeavesTheNextServerATurn() throws Exception {
    RoutingTable table = RoutingTableBuilder.create()
        .with(".failover.test", List.of(silentServer.hostAndPort(), answeringServer.hostAndPort()))
        .build();
    RoutingResolver resolver = new RoutingResolver(new SimpleResolver(answeringServer.address()));
    resolver.setRoutingTable(table);
    resolver.setTimeout(Duration.ofSeconds(2));

    long start = System.nanoTime();
    Message response = resolver.send(Message.newQuery(Record.newRecord(HOST, Type.A, DClass.IN)));
    Duration waited = Duration.ofNanos(System.nanoTime() - start);

    assertThat(((ARecord) response.getSectionArray(Section.ANSWER)[0]).getAddress(), is(InetAddress.getByName("10.0.0.7")));
    assertThat(silentServer.queries(), contains(Record.newRecord(HOST, Type.A, DClass.IN)));
    assertThat(waited, lessThan(Duration.ofSeconds(2)));
  }

  @Test
  void theTimeoutEndsTheLookupEvenPartWayThroughAServersTry() throws Exception {
    try (FakeDnsServer secondSilentServer = FakeDnsServer.startSilent()) {
      RoutingTable table = RoutingTableBuilder.create()
          .with(".failover.test", List.of(silentServer.hostAndPort(), secondSilentServer.hostAndPort()))
          .build();
      RoutingResolver resolver = new RoutingResolver(new SimpleResolver(answeringServer.address()));
      resolver.setRoutingTable(table);
      resolver.setTimeout(Duration.ofMillis(1500));

      long start = System.nanoTime();
      assertThrows(IOException.class, () -> resolver.send(Message.newQuery(Record.newRecord(HOST, Type.A, DClass.IN))));
      Duration waited = Duration.ofNanos(System.nanoTime() - start);

      assertThat(secondSilentServer.queries(), contains(Record.newRecord(HOST, Type.A, DClass.IN)));
      assertThat(waited, greaterThanOrEqualTo(Duration.ofMillis(1400)));
      assertThat(waited, lessThan(Duration.ofMillis(1900)));
    }
  }
}
