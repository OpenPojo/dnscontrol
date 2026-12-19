# Changelog

## 1.1.0

### Added
- A resolver timeout ([#12](https://github.com/OpenPojo/dnscontrol/issues/12)). `dnscontrol.timeout.ms` sets how long a
  DNS query waits on its route before giving up, for every route; unset keeps dnsjava's 10 s. A value that is not a
  whole number of milliseconds from 1 to 3600000 is ignored with a warning.
- `RoutingResolver.clearTimeout()` forgets a timeout set with `setTimeout`; it does nothing if none was set.
- `RoutingResolver.isAcceptedTimeout(Duration)` says whether `setTimeout` takes a timeout.
- `RoutingTable.resolvers()` lists the resolvers a table routes to. It has a default (none), so tables written for
  1.0.x still compile, but their routes keep dnsjava's timeout until they override it; a warning says so when a timeout
  is set. A route whose resolver does not take a timeout keeps its own, with a warning, and the other routes still get
  it.

### Changed
- `RoutingResolver.setTimeout(...)` applies the timeout to the default route and every routed one, including routing
  tables set later, instead of throwing "Operation not supported". `getTimeout()` reports it. A null timeout, or one
  that is not positive or is longer than an hour, is rejected.
- A route's servers share its timeout: each gets an equal part per try, at least 1 s and at most 5 s, and keeps
  dnsjava's 3 tries. A silent server therefore leaves the next one a turn whenever the timeout is longer than a second
  (at a second or less, the first server gets all of it); a timeout longer than 15 s per server is not all used. With
  the default 10 s, a route of three or more servers now gives each less than 5 s (3.3 s for three), so the last one
  is reached too.
- `DnsControl.uninstall()` forgets the timeout. An `install()` that fails part way now puts dnsjava's resolver and
  hosts file parser back and forgets the timeout, instead of leaving DNSControl's resolver in place.
- `NoOpResolver` (a suppressed route) accepts a timeout and ignores it.

## 1.0.2

### Fixed
- Failover between the servers of a route ([#48](https://github.com/OpenPojo/dnscontrol/issues/48)). Each server
  waited the full 10 s query timeout, so a first server that never answers failed the lookup without the next one
  being tried. Each server now gives up after 5 s, so the next server gets a turn.

## 1.0.1

### Fixed
- No logging binding is shipped any more. 1.0.0 brought `slf4j-jdk14` in at runtime, which never bound (dnsjava's
  `slf4j-api` 1.7 wins over the 2.x binding) and clashed with an application's own binding. dnsjava still logs
  through `slf4j-api`; add the binding of your choice to see its logs.

## 1.0.0

DNSControl is now a resolver plugin for Java 21+ built on dnsjava 3.7. The config file format is unchanged; how
DNSControl is activated, and what it runs on, are not.

### Breaking changes
- **Java 21 or later is required** (0.0.x ran on Java 7 and 8). Java 7/8 users stay on 0.0.8: branch
  `java8-maintenance`, tag `v0.0.8-java8-final`. That line is frozen.
- **New activation model.** DNSControl registers a JEP 418 `java.net.spi.InetAddressResolverProvider` and takes over
  JVM lookups as soon as its jar is on the class path. Drop
  `-Dsun.net.spi.nameservice.provider.1=dns,dnscontrol`: the `sun.net.spi.nameservice` hook it relied on is gone from
  the JDK, and so is DNSControl's `NameServiceDescriptor` and its reflection-based fallback for Java 9/10.
- **Removed API.** `DnsControl.SERVICE_TYPE` and `DnsControl.SERVICE_PROVIDER`; the packages
  `com.openpojo.dns.service.java.v7`, `com.openpojo.dns.service.java.v9`, `com.openpojo.dns.service.java.reflection`
  and `com.openpojo.dns.service.lookup` (with its subpackages); the initializers `DefaultResolver` and
  `DefaultIPv6Preference`, and `Initializer.JAVA_NET_PREFER_IPV6_ADDRESSES`.
- **Properties.** `java.net.preferIPv6Addresses` is no longer read by DNSControl; the JDK applies it through the lookup
  policy it hands every resolver. `sun.net.spi.nameservice.domain` still works but is deprecated in favour of
  `dnscontrol.search.domain` and logs a warning.
- **dnsjava 2.1.8 → 3.7.0.** Code that also uses dnsjava's API directly may need changes for dnsjava 3.

### Added
- No JVM flags needed: a jar on the class path plus a `dnscontrol.conf` is enough.
- `DnsControl.install()` and `DnsControl.uninstall()` for applications that use dnsjava's `Lookup` directly or want
  to choose when DNSControl starts.
- `dnscontrol.enabled=false` turns DNSControl off, e.g. when the jar arrives through a transitive dependency.
- `dnscontrol.autoinstall=false` keeps the JVM on its built-in resolver; only `install()` activates routing, for
  dnsjava `Lookup` users.
- `dnscontrol.search.domain` sets the search domain.
- DNS servers in the config file may carry a port: `host:port`, `[ipv6]`, `[ipv6]:port`, or a bare IPv6 address.
- The hosts file named by `jdk.net.hosts.file` is now served through dnsjava, still ahead of the routing table, and
  edits to it are picked up within `dnsjava.hostsfile.change_check_interval_ms` (DNSControl defaults it to 1000 ms). Reloads are safe under
  concurrent lookups.
- Answers are cached by dnsjava according to their DNS TTLs. DNSControl logs a warning when the JDK's own host name
  cache is left at its 30 s default, which sits above any resolver and ignores TTLs.
- `localhost` and the machine's own host name are answered by the JDK's built-in resolver.
- The JDK's IPv4/IPv6 lookup policy is honoured.

### Changed
- Queries go out through dnsjava 3.7's resolver: EDNS0 with a 1280-byte payload by default, and a retry over TCP when
  a UDP answer comes back truncated.
- Releases are built by GitHub Actions from a `v*` tag, signed, and published through the Central Publisher Portal.
  CI runs on Corretto 21, 25 and 27 (Linux) and 21 (macOS, Windows).

### Closed issues
- [#2](https://github.com/OpenPojo/dnscontrol/issues/2) Java 9+ support: replaced by the JEP 418 provider.
- [#6](https://github.com/OpenPojo/dnscontrol/issues/6) Register DNSControl in dev and test environments without JVM
  flags: put the jar on the test class path, or call `DnsControl.install()`.
- [#11](https://github.com/OpenPojo/dnscontrol/issues/11) `NullPointerException` when DNSControl starts before
  `InetAddress` is initialised: the JDK now loads the provider itself, and a cold-JVM test covers the first lookup.

## 0.0.8 and earlier
Java 7/8 releases, activated through `sun.net.spi.nameservice.provider.1`. See the `java8-maintenance` branch.
