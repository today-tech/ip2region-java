package infra.ip2region;

import org.jspecify.annotations.Nullable;

import infra.aot.hint.RuntimeHints;
import infra.aot.hint.RuntimeHintsRegistrar;
import infra.core.io.ClassPathResource;

import static infra.ip2region.IpSearcher.IPV4_LOCATION;
import static infra.ip2region.IpSearcher.IPV6_LOCATION;

/**
 * @author <a href="https://github.com/TAKETODAY">海子 Yang</a>
 * @since 1.0 2026/4/5 22:31
 */
class IpSearcherRuntimeHints implements RuntimeHintsRegistrar {

  @Override
  public void registerHints(RuntimeHints hints, @Nullable ClassLoader classLoader) {
    hints.resources().registerResource(new ClassPathResource(IPV4_LOCATION));
    hints.resources().registerResource(new ClassPathResource(IPV6_LOCATION));
  }

}
