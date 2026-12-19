## DNSControl [![CI](https://github.com/OpenPojo/dnscontrol/actions/workflows/ci.yml/badge.svg?branch=master)](https://github.com/OpenPojo/dnscontrol/actions/workflows/ci.yml) [![Coverage Status](https://coveralls.io/repos/github/OpenPojo/dnscontrol/badge.svg?branch=master)](https://coveralls.io/github/OpenPojo/dnscontrol?branch=master) [![Maven Central](https://img.shields.io/maven-central/v/com.openpojo/dnscontrol)](https://central.sonatype.com/artifact/com.openpojo/dnscontrol)
### Simplified control over DNS routing in Java
Pick which DNS servers answer for which hosts or domains, for the whole JVM, from one small config file.

DNSControl is a Java 21+ resolver plugin built on [dnsjava](https://github.com/dnsjava/dnsjava). It plugs into the
JDK through the standard `java.net.spi.InetAddressResolverProvider` service ([JEP 418](https://openjdk.org/jeps/418)),
so every `InetAddress` lookup in the JVM goes through its routing table. No JVM flags and no code changes are needed.

> [!IMPORTANT]
> **dnscontrol must come before dnsjava on the class path.** The JDK uses the first resolver provider it finds, and
> dnsjava ships one too. If dnsjava's comes first, DNSControl silently does nothing: lookups go to the system DNS
> and nothing reports an error. You don't need to declare dnsjava: dnscontrol brings it in, and Maven then gets the
> order right. To use a different dnsjava version, pin it in `<dependencyManagement>` rather than declaring it as a
> dependency. See [Class path order](#class-path-order) for how to set the order and check it.

#### Quick start
Requires Java 21 or later.

1. Add the dependency (it brings dnsjava 3.7 with it):
   ```xml
   <dependency>
     <groupId>com.openpojo</groupId>
     <artifactId>dnscontrol</artifactId>
     <version>1.0.1</version>
   </dependency>
   ```
   Gradle: `implementation 'com.openpojo:dnscontrol:1.0.1'`. Without a build tool, put `dnscontrol-1.0.1.jar`,
   `dnsjava-3.7.0.jar` and `slf4j-api-1.7.36.jar` (which dnsjava logs through) on the class path, in that order.
2. Drop a `dnscontrol.conf` into a directory on the class path (or the working directory), or point
   `-Ddnscontrol.conf.file` at one.
3. Start the application as usual. DNSControl installs itself on the first host name lookup.

#### Config file
A Java properties file: the left-hand side is the destination, the right-hand side a comma-separated list of DNS
servers.
```properties
# Selection order is more specific wins
# For example, if you have a host, domain, and default override, they will be processed in that order.
# The left hand side is the destination to override, the right hand is the list of dns servers to use.
# Left hand entries should be unique, one entry per destination.
# Don't need to suffix your entries with "." dot, this is implied, meaning, default domain will not be appended.

# Setup default DNS servers, this is optional.
# If not defined, the current host DNS servers will be used if unset (i.e. resolv.conf).
.=10.0.0.1,10.0.0.2

# Override DNS lookups for specific hosts
www.openpojo.com=10.1.1.1

# Override DNS lookups for whole domains (starts with "." dot),
# This will override lookups for *.openpojo.com (i.e. some.host.openpojo.com)
.openpojo.com=10.0.2.2

# Suppress any queries that you'd like to never resolve
hiddenhost.openpojo.com=

# Finally if you want to use your current system's DNS servers without having to know the entries.
unchanged.resolution.openpojo.com=SYSTEM

# A server may carry a port; IPv6 addresses take brackets when they do
.lab.openpojo.com=10.0.3.3:5353,[2001:db8::53]:5353
```
- A server is an IP address, optionally with a port (`host:port`, `[ipv6]:port`); the port defaults to 53.
- `SYSTEM` stands for the machine's own DNS servers (e.g. `/etc/resolv.conf`).
- An empty value suppresses the destination: no server is asked and the lookup fails.
- Anything that matches no entry goes to the `.` servers if set, otherwise to the machine's own DNS servers.
- `dnscontrol.conf.file` is looked up on the class path first, then as a file path. A file packed inside a jar is
  not read. With no config file at all, DNSControl still serves the hosts file and the TTL-respecting cache below.

#### Timeouts
A DNS query gives up after 10 s, dnsjava's default. `-Ddnscontrol.timeout.ms=3000` changes that for every route, and
so does `Lookup.getDefaultResolver().setTimeout(...)` once DNSControl is installed; values above one hour are
rejected. The time is shared between a route's servers so a server that never answers still leaves the next one a
turn: each server gets an equal part per try, at least 1 s and at most 5 s, and dnsjava tries each server up to 3
times. Two servers with a 3 s timeout get 1.5 s each; three with a 1 s timeout get 1 s each, so only the first is
asked. A server that does not answer is given up on after 15 s whatever the timeout, so on a one-server route a
timeout above 15 s makes no difference. A `RoutingTable` you write yourself gets the timeout only if it overrides
`resolvers()`; if it does not, a warning says so. Its resolvers' own timeouts are replaced, and `clearTimeout()` (or
`uninstall()`) puts them back to dnsjava's defaults, not to what they were before.

`InetAddress.getByName` asks for IPv4 and IPv6 addresses one after the other, so a name on a route that does not
answer can take twice the timeout, and longer when a search domain adds more names to try.

`DnsControl.uninstall()` forgets the timeout.

#### Hosts file
`-Djdk.net.hosts.file=/path/to/hosts` gives DNSControl a hosts file that is checked before any DNS server. Unlike the
JDK's built-in resolver, where that property replaces DNS altogether, here names not in the file still go through the
routing table. Edits to the file are picked up within `dnsjava.hostsfile.change_check_interval_ms`, which DNSControl
defaults to 1000 ms (dnsjava's own default is five minutes). Without the property, dnsjava reads the system hosts file.

`localhost` and the machine's own host name are always answered by the JDK's built-in resolver.

#### JVM host name cache
The JDK caches every successful lookup for 30 seconds (failed ones for 10) by default. That cache sits above any
resolver provider, so above DNSControl, and it ignores DNS record TTLs. To let DNSControl's TTL-respecting cache
decide, turn the JDK cache off:
```sh
java -Dsun.net.inetaddr.ttl=0 ...
```
or set `networkaddress.cache.ttl=0` in the JDK's `java.security` file (that is a security property, not a system
property). DNSControl logs one warning at install when neither is set; any explicit value silences it.

#### Properties
| Property | Default | What it does |
|---|---|---|
| `dnscontrol.conf.file` | `dnscontrol.conf` | Routing config: class path resource first, then file path. |
| `dnscontrol.enabled` | `true` | `false` turns DNSControl off completely: the JVM keeps its built-in resolver and `DnsControl.install()` does nothing. Useful when the jar arrives through a transitive dependency. |
| `dnscontrol.autoinstall` | `true` | `false` stops the plugin from taking over JVM lookups: `InetAddress` stays with the built-in resolver for the life of the JVM. `DnsControl.install()` then routes only code that uses dnsjava's `Lookup` directly. |
| `dnscontrol.timeout.ms` | dnsjava: 10000 | How long a DNS query waits on its route before giving up, in milliseconds (1 to 3600000), for every route; shared between the route's servers (see Timeouts). Any other value is ignored with a warning. |
| `dnscontrol.search.domain` | unset | Search domain appended to names that are not fully qualified. |
| `sun.net.spi.nameservice.domain` | unset | Deprecated alias of `dnscontrol.search.domain`; logs a warning when used. |
| `sun.net.spi.nameservice.nameservers` | unset | Comma-separated default DNS servers, used in place of the machine's own when the config file has no `.` entry. |
| `jdk.net.hosts.file` | unset | Hosts file checked before DNS (see above). |
| `dnsjava.hostsfile.change_check_interval_ms` | `1000` | How often that hosts file is re-checked for edits (dnsjava's property; DNSControl sets the default). |
| `sun.net.inetaddr.ttl` / `networkaddress.cache.ttl` | JDK: 30 s | JDK host name cache (see above). |

#### Programmatic use
Applications that use dnsjava's `Lookup` directly, or that run with `dnscontrol.autoinstall=false`, can install
DNSControl themselves. `install()` loads the config file (if any) and makes the routing resolver dnsjava's default:
```java
DnsControl.install();
Record[] answers = new Lookup("www.openpojo.com", Type.A).run();
```
Routes can also be built in code instead of (or on top of) a config file:
```java
RoutingTable table = RoutingTableBuilder.create()
    .with(".openpojo.com", List.of("10.0.2.2"))
    .with("www.openpojo.com", List.of("10.1.1.1:5353"))
    .with("hiddenhost.openpojo.com", List.of())
    .build();
DnsControl.install().setRoutingTable(table);
```
`DnsControl.uninstall()` gives dnsjava back the resolver and hosts file it had before.

#### Class path order
The JDK uses the first `InetAddressResolverProvider` it finds on the class path. dnsjava ships one too, which is off
unless `org.dnsjava.spi.enable=true`. If the dnsjava jar comes before dnscontrol, the JDK picks dnsjava's provider,
keeps its built-in resolver, and DNSControl never runs. Nothing fails: lookups simply go to the system DNS.

**Maven** puts a direct dependency ahead of its transitive ones. dnscontrol brings dnsjava in, so you don't need to
declare it, and the order comes out right. To use a different dnsjava version (for example, for a security fix), pin
it in `<dependencyManagement>`. That changes the version without moving dnsjava ahead of dnscontrol:
```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>dnsjava</groupId>
      <artifactId>dnsjava</artifactId>
      <version>3.7.1</version>
    </dependency>
  </dependencies>
</dependencyManagement>
```
If your project uses dnsjava's API and declares it as a dependency, declare dnscontrol first:
```xml
<dependencies>
  <dependency>
    <groupId>com.openpojo</groupId>
    <artifactId>dnscontrol</artifactId>
    <version>1.0.1</version>
  </dependency>
  <dependency>
    <groupId>dnsjava</groupId>
    <artifactId>dnsjava</artifactId>
    <version>3.7.0</version>
  </dependency>
</dependencies>
```
`mvn dependency:build-classpath` prints the resulting order: the dnscontrol jar must come before the dnsjava jar.

**Plain `java -cp`:** list dnscontrol first.
```sh
java -cp dnscontrol-1.0.1.jar:dnsjava-3.7.0.jar:slf4j-api-1.7.36.jar:app.jar com.example.Main
```

**Shaded (uber) jars** merge the `META-INF/services` files of every jar into one. Use the Maven Shade plugin's
`ServicesResourceTransformer` so both entries are kept (without it, only one of the two files survives), then check
that DNSControl's entry is the first line:
```sh
unzip -p app.jar META-INF/services/java.net.spi.InetAddressResolverProvider
```

**Check at runtime** which provider the JDK will use, from inside the application:
```java
ServiceLoader.load(java.net.spi.InetAddressResolverProvider.class).findFirst()
    .ifPresent(provider -> System.out.println(provider.getClass().getName()));
```
It should print `com.openpojo.dns.service.java.spi.DnsControlResolverProvider`.

**If you cannot change the order**, run with `-Dorg.dnsjava.spi.enable=true` and call `DnsControl.install()` early
at startup: dnsjava's provider then answers through the resolver DNSControl installed.

#### Building
```sh
./mvnw verify
```
Needs JDK 21 or later; the build is tested on 21, 25 and 27. See [CHANGELOG.md](CHANGELOG.md) for what changed in
each release.

Builds on the functionality provided by [dnsjava](https://github.com/dnsjava/dnsjava).
