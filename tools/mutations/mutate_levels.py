import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import mutation_engine

ROOT = mutation_engine.project_root()
MAIN = os.path.join(ROOT, "src", "main", "scala", "dev", "kirdin", "delivery")
STORE = os.path.join(MAIN, "store", "DoobieQuoteStore.scala")
SERVICE = os.path.join(MAIN, "service", "DeliveryQuotes.scala")
HTTP = os.path.join(MAIN, "api", "DeliveryHttp.scala")
GEO = os.path.join(MAIN, "geo", "HttpGeoClient.scala")
MIGRATION = os.path.join(ROOT, "src", "main", "resources", "db", "migration", "V1__delivery_quote.sql")

CHECK_CONSTRAINT = (
    "    CONSTRAINT delivery_quote_outcome_chk CHECK (\n"
    "        (cost IS NOT NULL AND reason IS NULL AND zone IS NOT NULL)\n"
    "        OR\n"
    "        (cost IS NULL AND reason IS NOT NULL)\n"
    "    )\n"
)

MUTANTS = [
    ("H01", STORE, "latest returns the first quote",
     '"ORDER BY id DESC LIMIT 1").option', '"ORDER BY id ASC LIMIT 1").option'),
    ("H02", MIGRATION, "no CHECK constraint", CHECK_CONSTRAINT, "    CHECK (true)\n"),
    ("H03", HTTP, "timeout mapped to 502",
     "case RefusalReason.GeoTimeout     => GatewayTimeoutError(reason.code, reason.message)",
     "case RefusalReason.GeoTimeout     => BadGatewayError(reason.code, reason.message)"),
    ("H04", SERVICE, "timeout reported as unavailable",
     "case _: GeoTimedOut => RefusalReason.GeoTimeout", "case _: GeoTimedOut => RefusalReason.GeoUnavailable"),
    ("H05", GEO, "lowercase zone accepted",
     ".fromCode(reply.zone)", ".fromCode(reply.zone.toUpperCase)"),
    ("H06", HTTP, "unreadable request: default handler",
     "Http4sServerInterpreter[F](options).toRoutes(", "Http4sServerInterpreter[F]().toRoutes("),
    ("H07", SERVICE, "latest: no trim",
     "store.findLatest(OrderId(orderId.value.trim))", "store.findLatest(orderId)"),
    ("H08", SERVICE, "offer stored with zero cost",
     "cost = Some(cost),", "cost = Some(BigDecimal(0)),"),
    ("H09", SERVICE, "refusal before Geo Service not stored",
     "case Left(reason) =>\n            refuse(request, reason, zone = None).as(QuoteOutcome.Refused(reason))",
     "case Left(reason) =>\n            (QuoteOutcome.Refused(reason): QuoteOutcome).pure[F]"),
]

if __name__ == "__main__":
    only = set(sys.argv[1:])
    unknown = only - {mutant[0] for mutant in MUTANTS}
    if unknown:
        raise SystemExit("unknown mutants: %s" % ", ".join(sorted(unknown)))
    mutation_engine.run(
        ROOT,
        os.path.join(ROOT, "target", "mutations", "levels-results.json"),
        [mutant for mutant in MUTANTS if not only or mutant[0] in only],
        ["testOnly dev.kirdin.delivery.api.* dev.kirdin.delivery.contract.* dev.kirdin.delivery.system.*"],
    )
