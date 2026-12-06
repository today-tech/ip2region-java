package infra.ip2region;

import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.HexFormat;

/**
 * Parses numeric IP literals without DNS or IPv4-mapped address conversion.
 */
final class IpAddress {

  private IpAddress() {
  }

  static byte[] parse(@Nullable String ip) {
    if (ip == null || ip.isEmpty() || ip.length() > 45) {
      throw invalid(ip);
    }
    if (ip.indexOf(':') == -1) {
      byte[] address = new byte[4];
      parseIpv4(ip, ip, address, 0);
      return address;
    }

    byte[] address = new byte[16];
    int compression = ip.indexOf("::");
    if (compression == -1) {
      if (parseGroups(ip, ip, address, 0, true) != address.length) {
        throw invalid(ip);
      }
    }
    else {
      int left = parseGroups(ip.substring(0, compression), ip, address, 0, false);
      int end = parseGroups(ip.substring(compression + 2), ip, address, left, true);
      if (end >= address.length) {
        throw invalid(ip);
      }
      int rightStart = address.length - (end - left);
      System.arraycopy(address, left, address, rightStart, end - left);
      Arrays.fill(address, left, rightStart, (byte) 0);
    }
    return address;
  }

  private static int parseGroups(String groups, String ip, byte[] address, int offset, boolean allowIpv4Tail) {
    if (groups.isEmpty()) {
      return offset;
    }
    String[] parts = groups.split(":", -1);
    for (int i = 0; i < parts.length; i++) {
      String part = parts[i];
      if (allowIpv4Tail && i == parts.length - 1 && part.indexOf('.') >= 0) {
        parseIpv4(part, ip, address, offset);
        return offset + 4;
      }
      if (part.isEmpty() || part.length() > 4 || offset + 2 > address.length) {
        throw invalid(ip);
      }
      int group;
      try {
        group = HexFormat.fromHexDigits(part);
      }
      catch (NumberFormatException e) {
        throw invalid(ip);
      }
      address[offset++] = (byte) (group >>> 8);
      address[offset++] = (byte) group;
    }
    return offset;
  }

  private static void parseIpv4(String literal, String ip, byte[] address, int offset) {
    String[] parts = literal.split("\\.", -1);
    if (parts.length != 4 || offset + 4 > address.length) {
      throw invalid(ip);
    }
    for (String part : parts) {
      if (part.isEmpty() || part.length() > 3) {
        throw invalid(ip);
      }
      int octet = 0;
      for (int i = 0; i < part.length(); i++) {
        int digit = part.charAt(i) - '0';
        if (digit < 0 || digit > 9) {
          throw invalid(ip);
        }
        octet = octet * 10 + digit;
      }
      if (octet > 255) {
        throw invalid(ip);
      }
      address[offset++] = (byte) octet;
    }
  }

  private static IllegalArgumentException invalid(@Nullable String ip) {
    return new IllegalArgumentException("Invalid IP address: " + ip);
  }

}
