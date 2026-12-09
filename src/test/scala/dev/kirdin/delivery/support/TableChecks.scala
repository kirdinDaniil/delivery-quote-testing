package dev.kirdin.delivery.support

import munit.{Compare, FunSuite, Location}

/** Табличная проверка для MUnit: строка таблицы равна одному случаю, сообщение об ошибке называет случай. */
trait TableChecks { self: FunSuite =>

  protected def checkRows[A, B](rows: (String, A, B)*)(actual: A => B)(
      implicit loc: Location,
      compare: Compare[B, B]
  ): Unit =
    rows.foreach { case (name, input, expected) =>
      assertEquals(actual(input), expected, s"случай: $name")(loc, compare)
    }
}
