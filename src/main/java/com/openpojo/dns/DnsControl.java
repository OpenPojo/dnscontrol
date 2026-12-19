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

package com.openpojo.dns;

import java.net.UnknownHostException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import com.openpojo.dns.cache.JdkAddressCache;
import com.openpojo.dns.config.DnsConfigReader;
import com.openpojo.dns.config.DnsConfigReaderFactory;
import com.openpojo.dns.exception.RouteSetupException;
import com.openpojo.dns.hosts.HostsFileWatcher;
import com.openpojo.dns.resolve.RoutingResolver;
import com.openpojo.dns.routing.RoutingTable;
import com.openpojo.dns.routing.impl.RoutingTableBuilder;
import com.openpojo.dns.service.initialize.DefaultDomain;
import org.xbill.DNS.ExtendedResolver;
import org.xbill.DNS.Lookup;
import org.xbill.DNS.hosts.HostsFileParser;
import org.xbill.DNS.Resolver;

import static com.openpojo.dns.cache.CacheControl.resetCache;
import static com.openpojo.dns.resolve.ResolverFactory.extendedResolverFor;
import static com.openpojo.dns.routing.RoutingTable.DOT;

/**
 * @author oshoukry
 */
public class DnsControl {
  private static final Logger LOGGER = Logger.getLogger(DnsControl.class.getName());

  private final RoutingResolver routingResolver;
  private final Resolver defaultResolver;
  private boolean installed;
  private Resolver resolverBeforeInstall;
  private HostsFileParser hostsFileParserBeforeInstall;
  private HostsFileWatcher hostsFileWatcher;

  public static DnsControl getInstance() {
    return Instance.INSTANCE.get();
  }

  public static DnsControl recreateInstance() {
    Instance.INSTANCE.set(new DnsControl());
    return Instance.INSTANCE.get();
  }

  /**
   * Wires DNSControl into dnsjava: loads the routing table from the configuration file (if any) and makes the routing
   * resolver dnsjava's default, so every {@link Lookup} is routed.
   */
  public static DnsControl install() {
    DnsControl control = getInstance();
    control.installIntoDnsjava();
    return control;
  }

  /**
   * Undoes {@link #install()}: dnsjava gets back the default resolver and hosts file parser it had before, and the
   * timeout returns to dnsjava's default so the next install starts from its own configuration.
   */
  public static void uninstall() {
    getInstance().uninstallFromDnsjava();
  }

  /** Set to {@code false} to make {@link #install()} a no-op, e.g. when the jar arrives through a transitive dependency. */
  public static final String ENABLED = "dnscontrol.enabled";

  /** True when {@code dnscontrol.enabled=false}: install() does nothing and the JVM keeps its built-in resolver. */
  public static boolean isDisabled() {
    return "false".equalsIgnoreCase(System.getProperty(ENABLED));
  }

  private synchronized void installIntoDnsjava() {
    if (installed || isDisabled())
      return;
    resolverBeforeInstall = Lookup.getDefaultResolver();
    hostsFileParserBeforeInstall = Lookup.getDefaultHostsFileParser();

    new DefaultDomain().init();
    try {
      configuredTimeout().ifPresent(routingResolver::setTimeout);
      RoutingTableBuilder builder = RoutingTableBuilder.create().with(DnsConfigReaderFactory.getDnsConfigFileReader());
      if (!builder.getDestinationMap().isEmpty())
        setRoutingTable(builder.build());
      registerRoutingResolver();
      hostsFileWatcher = installHostsFile();
      JdkAddressCache.forThisJvm().warnIfAtDefault();
    } catch (RuntimeException e) {
      try {
        restoreDnsjava();
      } catch (RuntimeException alsoFailed) {
        e.addSuppressed(alsoFailed);
      }
      throw e;
    }
    installed = true;
  }

  private synchronized void uninstallFromDnsjava() {
    if (!installed)
      return;
    restoreDnsjava();
    installed = false;
  }

  /**
   * Undoes what install() changed in dnsjava: closes the hosts file watcher, puts back dnsjava's resolver and hosts file
   * parser, and forgets the timeout. The search domain and the routing table are left as they are. Run by uninstall()
   * and by an install() that fails part way.
   */
  private void restoreDnsjava() {
    if (hostsFileWatcher != null) {
      hostsFileWatcher.close();
      hostsFileWatcher = null;
    }
    Lookup.setDefaultResolver(resolverBeforeInstall);
    Lookup.setDefaultHostsFileParser(hostsFileParserBeforeInstall);
    routingResolver.clearTimeout();
  }

  /** How long, in milliseconds, a lookup waits on its route before giving up; dnsjava's own default (10 s) when unset. */
  public static final String TIMEOUT_MS = "dnscontrol.timeout.ms";

  /** The timeout {@link #TIMEOUT_MS} asks for; empty when it is unset, or not a whole number from 1 ms to an hour. */
  private static Optional<Duration> configuredTimeout() {
    String timeoutMs = System.getProperty(TIMEOUT_MS);
    if (timeoutMs == null)
      return Optional.empty();
    Optional<Duration> timeout = wholeNumber(timeoutMs.strip())
        .map(Duration::ofMillis)
        .filter(RoutingResolver::isAcceptedTimeout);
    if (timeout.isEmpty())
      LOGGER.warning("Ignoring " + TIMEOUT_MS + "=[" + timeoutMs + "]: not a whole number of milliseconds from 1 to "
          + RoutingResolver.MAX_TIMEOUT.toMillis() + "; lookups keep their current timeout");
    return timeout;
  }

  private static Optional<Long> wholeNumber(String text) {
    try {
      return Optional.of(Long.parseLong(text));
    } catch (NumberFormatException e) {
      return Optional.empty();
    }
  }

  /** The JDK's own property for an alternate hosts file; honoured here because dnsjava only knows the system one. */
  public static final String JDK_NET_HOSTS_FILE = "jdk.net.hosts.file";

  /** dnsjava's own knob for how often a hosts file is re-checked for changes; dnsjava defaults it to five minutes. */
  public static final String DNSJAVA_HOSTS_FILE_CHECK_INTERVAL = "dnsjava.hostsfile.change_check_interval_ms";
  /** DNSControl's default for that knob, so an edited hosts file is seen within a second instead of five minutes. */
  public static final String DEFAULT_HOSTS_FILE_CHECK_INTERVAL_MS = "1000";

  private static HostsFileWatcher installHostsFile() {
    String hostsFile = System.getProperty(JDK_NET_HOSTS_FILE);
    if (hostsFile == null)
      return null;
    if (System.getProperty(DNSJAVA_HOSTS_FILE_CHECK_INTERVAL) == null)
      System.setProperty(DNSJAVA_HOSTS_FILE_CHECK_INTERVAL, DEFAULT_HOSTS_FILE_CHECK_INTERVAL_MS);
    Duration checkInterval = Duration.ofMillis(Long.parseLong(System.getProperty(DNSJAVA_HOSTS_FILE_CHECK_INTERVAL)));
    return HostsFileWatcher.watch(Path.of(hostsFile), checkInterval);
  }

  public void setRoutingTable(RoutingTable routingTable) {
    routingResolver.setRoutingTable(routingTable);
    resetCache();
    registerRoutingResolver();
  }

  public synchronized void registerRoutingResolver() {
    if (!isRoutingResolverRegistered())
      Lookup.setDefaultResolver(routingResolver);
  }

  public synchronized boolean isRoutingResolverRegistered() {
    return routingResolver == Lookup.getDefaultResolver();
  }

  public synchronized void unRegisterRoutingResolver() {
    Lookup.setDefaultResolver(defaultResolver);
  }

  private DnsControl() {
    defaultResolver = createExtendedResolver(DnsConfigReaderFactory.getDefaultDnsConfigReader());
    routingResolver = new RoutingResolver(defaultResolver);
  }

  private ExtendedResolver createExtendedResolver(DnsConfigReader configReader) {
    try {
      return extendedResolverFor(configReader.getConfiguration().get(DOT));
    } catch (UnknownHostException e) {
      throw RouteSetupException.getInstance("Unknown host defined in configuration reader [" + configReader + "] " + e.getMessage(), e);
    }
  }

  private static class Instance {
    private static final AtomicReference<DnsControl> INSTANCE = new AtomicReference<>(new DnsControl());
  }
}
