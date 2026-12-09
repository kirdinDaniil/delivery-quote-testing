import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import mutation_engine

ROOT = mutation_engine.project_root()
PRICING = os.path.join(ROOT, "src", "main", "scala", "dev", "kirdin", "delivery", "pricing")
TARIFF = os.path.join(PRICING, "Tariff.scala")
RULES = os.path.join(PRICING, "ShipmentRules.scala")

MUTANTS = [
    ("M01", TARIFF, "included weight 6 kg instead of 5",
     "val IncludedWeightKg: BigDecimal = BigDecimal(5)", "val IncludedWeightKg: BigDecimal = BigDecimal(6)"),
    ("M02", TARIFF, "extra charge 51 instead of 50",
     "val ExtraPerStartedKg: BigDecimal = BigDecimal(50)", "val ExtraPerStartedKg: BigDecimal = BigDecimal(51)"),
    ("M03", TARIFF, "weight limit 31 kg instead of 30",
     "val MaxWeightKg: BigDecimal = BigDecimal(30)", "val MaxWeightKg: BigDecimal = BigDecimal(31)"),
    ("M04", TARIFF, "LOCAL free from 5001",
     "val LocalFreeFrom: BigDecimal = BigDecimal(5000)", "val LocalFreeFrom: BigDecimal = BigDecimal(5001)"),
    ("M05", TARIFF, "REGIONAL free from 7999",
     "val RegionalFreeFrom: BigDecimal = BigDecimal(8000)", "val RegionalFreeFrom: BigDecimal = BigDecimal(7999)"),
    ("M06", TARIFF, "LOCAL threshold excludes equality",
     "case DeliveryZone.Local    => orderAmount.compare(LocalFreeFrom) >= 0",
     "case DeliveryZone.Local    => orderAmount.compare(LocalFreeFrom) > 0"),
    ("M07", TARIFF, "REGIONAL threshold excludes equality",
     "case DeliveryZone.Regional => orderAmount.compare(RegionalFreeFrom) >= 0",
     "case DeliveryZone.Regional => orderAmount.compare(RegionalFreeFrom) > 0"),
    ("M08", TARIFF, "REMOTE can be free",
     "case DeliveryZone.Remote   => false", "case DeliveryZone.Remote   => true"),
    ("M09", TARIFF, "REGIONAL fare 300",
     "case DeliveryZone.Regional => BigDecimal(500)", "case DeliveryZone.Regional => BigDecimal(300)"),
    ("M10", TARIFF, "REMOTE fare 500",
     "case DeliveryZone.Remote   => BigDecimal(800)", "case DeliveryZone.Remote   => BigDecimal(500)"),
    ("M11", TARIFF, "extra charge without rounding up",
     "Amounts.normalize(Amounts.roundUpToWhole(excess) * ExtraPerStartedKg)",
     "Amounts.normalize(excess * ExtraPerStartedKg)"),
    ("M12", TARIFF, "extra charge dropped",
     "else Amounts.normalize(baseFare(zone) + extraWeightCharge(weightKg))",
     "else Amounts.normalize(baseFare(zone))"),
    ("M13", TARIFF, "free delivery ignored",
     "if (freeDelivery(zone, orderAmount)) Amounts.Zero", "if (false) Amounts.Zero"),
    ("M14", TARIFF, "excess < 0 (equivalent)",
     "if (excess.compare(Amounts.Zero) <= 0) Amounts.Zero", "if (excess.compare(Amounts.Zero) < 0) Amounts.Zero"),
    ("M15", RULES, "zero weight allowed",
     "if (weight.compare(Amounts.Zero) <= 0) Left(RefusalReason.WeightNotPositive)",
     "if (weight.compare(Amounts.Zero) < 0) Left(RefusalReason.WeightNotPositive)"),
    ("M16", RULES, "exactly 30 kg rejected",
     "else if (weight.compare(Tariff.MaxWeightKg) > 0)", "else if (weight.compare(Tariff.MaxWeightKg) >= 0)"),
    ("M17", RULES, "PICKUP_ONLY only when every item is pickup",
     "normalized.items.exists(_.category.contains(ItemCategory.PickupOnly))",
     "normalized.items.forall(_.category.contains(ItemCategory.PickupOnly))"),
    ("M18", RULES, "orderId not trimmed",
     "orderId = OrderId(request.orderId.value.trim),", "orderId = OrderId(request.orderId.value),"),
    ("M19", RULES, "address not trimmed",
     "address = Address(request.address.value.trim),", "address = Address(request.address.value),"),
    ("M20", RULES, "zero price rejected",
     "item.sku.value.nonEmpty &&\n          item.price >= 0 &&", "item.sku.value.nonEmpty &&\n          item.price > 0 &&"),
    ("M21", RULES, "empty item list allowed",
     "request.items.nonEmpty &&", "true &&"),
    ("M22", RULES, "weight summed from prices",
     "val weight = items.foldLeft(Amounts.Zero)((acc, item) => acc + item.weightKg)",
     "val weight = items.foldLeft(Amounts.Zero)((acc, item) => acc + item.price)"),
    ("M23", RULES, "amount counted as number of items",
     "val amount = items.foldLeft(Amounts.Zero)((acc, item) => acc + item.price)",
     "val amount = items.foldLeft(Amounts.Zero)((acc, item) => acc + BigDecimal(1))"),
    ("M24", RULES, "category may be missing",
     "item.category.isDefined", "true"),
    ("M25", RULES, "negative item weight allowed",
     "item.weightKg >= 0 &&", "true &&"),
    ("M26", RULES, "PICKUP_ONLY checked before the weight limit",
     "else if (weight.compare(Tariff.MaxWeightKg) > 0) Left(RefusalReason.WeightLimitExceeded)\n"
     "      else if (normalized.items.exists(_.category.contains(ItemCategory.PickupOnly))) Left(RefusalReason.PickupOnly)",
     "else if (normalized.items.exists(_.category.contains(ItemCategory.PickupOnly))) Left(RefusalReason.PickupOnly)\n"
     "      else if (weight.compare(Tariff.MaxWeightKg) > 0) Left(RefusalReason.WeightLimitExceeded)"),
    ("M27", RULES, "PICKUP_ONLY checked before the zero weight",
     "if (weight.compare(Amounts.Zero) <= 0) Left(RefusalReason.WeightNotPositive)",
     "if (normalized.items.exists(_.category.contains(ItemCategory.PickupOnly))) Left(RefusalReason.PickupOnly)\n"
     "      else if (weight.compare(Amounts.Zero) <= 0) Left(RefusalReason.WeightNotPositive)"),
]

if __name__ == "__main__":
    only = set(sys.argv[1:])
    unknown = only - {mutant[0] for mutant in MUTANTS}
    if unknown:
        raise SystemExit("unknown mutants: %s" % ", ".join(sorted(unknown)))
    mutation_engine.run(
        ROOT,
        os.path.join(ROOT, "target", "mutations", "unit-results.json"),
        [mutant for mutant in MUTANTS if not only or mutant[0] in only],
        ["testOnly dev.kirdin.delivery.unit.*"],
    )
