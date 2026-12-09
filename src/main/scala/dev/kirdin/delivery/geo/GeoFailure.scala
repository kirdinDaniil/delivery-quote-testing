package dev.kirdin.delivery.geo

sealed abstract class GeoFailure(message: String) extends RuntimeException(message)

final case class GeoContractBroken(detail: String) extends GeoFailure(detail)

final case class GeoTimedOut(detail: String) extends GeoFailure(detail)

final case class GeoUnreachable(detail: String) extends GeoFailure(detail)
