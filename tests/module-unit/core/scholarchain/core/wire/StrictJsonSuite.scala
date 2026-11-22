package scholarchain.core.wire

import scala.util.Try

import munit.FunSuite

import scholarchain.core.wire.StrictJson.{read, write}

class StrictJsonSuite extends FunSuite:

  private def ok[T: StrictJson.Reader](json: String, expected: T): Unit =
    assertEquals(read[T](json), expected, json)

  private def bad[T: StrictJson.Reader](json: String): Unit =
    assert(Try(read[T](json)).isFailure, s"$json should be rejected")

  test("Int takes only integral numbers within Int range") {
    ok[Int]("5", 5)
    ok[Int]("-7.0", -7)
    ok[Int]("2147483647", Int.MaxValue)
    List("1.5", "2147483648", "-2147483649", "\"5\"", "null", "true", "1e400").foreach(bad[Int])
  }

  test("Long takes only integral numbers of magnitude at most 2^53-1") {
    ok[Long]("9007199254740991", (1L << 53) - 1)
    ok[Long]("-9007199254740991", -((1L << 53) - 1))
    List("9007199254740992", "9007199254740993", "1.5", "\"5\"", "null", "false").foreach(bad[Long])
  }

  test("Long writer refuses magnitudes of 2^53 or more") {
    assertEquals(write(42L), "42")
    List(1L << 53, Long.MaxValue, Long.MinValue).foreach(v => assert(Try(write(v)).isFailure))
  }

  test("Double takes finite numbers only") {
    ok[Double]("1.25", 1.25)
    ok[Double]("3", 3.0)
    List("\"1.25\"", "null", "true", "1e999").foreach(bad[Double])
    assert(Try(write(Double.NaN)).isFailure)
    assert(Try(write(Double.PositiveInfinity)).isFailure)
  }

  test("Boolean takes true or false only") {
    ok[Boolean]("true", true)
    ok[Boolean]("false", false)
    List("\"true\"", "1", "0", "null").foreach(bad[Boolean])
  }

  test("null is accepted for Option fields only") {
    ok[Option[Int]]("null", None)
    ok[Option[Int]]("3", Some(3))
    bad[Option[Int]]("\"3\"")
    ok[Map[String, Double]]("""{"a":0.5}""", Map("a" -> 0.5))
    bad[Map[String, Double]]("""{"a":null}""")
    bad[Map[String, Double]]("""{"a":"0.5"}""")
  }
