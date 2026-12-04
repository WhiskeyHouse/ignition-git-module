from testing.decorators import test
from testing.assertions import assert_equal


@test
def test_add():
	assert_equal(2, 1 + 1)


@test
def test_sub():
	assert_equal(0, 1 - 1)


@test
def test_wrong():
	assert_equal(3, 1 + 1)
