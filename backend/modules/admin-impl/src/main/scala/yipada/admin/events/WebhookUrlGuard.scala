package yipada.admin.events

import java.net.{Inet6Address, InetAddress, UnknownHostException}

/**
 * Blocks webhook destinations that point at internal infrastructure (SSRF protection). Used both when a destination is
 * saved and again right before each delivery, because DNS can change in between.
 */
object WebhookUrlGuard {

  def isBlockedHost(host: String, allowLocalUrls: Boolean): Boolean =
    if allowLocalUrls then false
    else {
      val h       = host.toLowerCase.stripPrefix("[").stripSuffix("]")
      val blocked = h == "localhost" ||
        h == "metadata.google.internal" ||
        h.endsWith(".internal") ||
        h.endsWith(".local")

      blocked ||
      (try InetAddress.getAllByName(h).exists(isBlockedAddress)
      catch { case _: UnknownHostException => false })
    }

  private def isBlockedAddress(addr: InetAddress): Boolean =
    addr.isLoopbackAddress ||
      addr.isSiteLocalAddress ||
      addr.isLinkLocalAddress ||
      addr.isAnyLocalAddress ||
      addr.isMulticastAddress ||
      isUniqueLocalIpv6(addr)

  // fc00::/7 (IPv6 unique local), not covered by isSiteLocalAddress (fec0::/10 only)
  private def isUniqueLocalIpv6(addr: InetAddress): Boolean =
    addr match {
      case a: Inet6Address => (a.getAddress()(0) & 0xfe) == 0xfc
      case _               => false
    }
}
