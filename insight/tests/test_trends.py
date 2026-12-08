from insight.app import camel
from insight.data import HOURS
from insight.trends import daypart_case


def test_every_hour_falls_in_exactly_one_part_of_the_day():
    sql = daypart_case("t")
    assert sql.count("when ") == len(HOURS)
    covered = []
    for start, end in HOURS.values():
        covered += list(range(start, end)) if start < end else list(range(start, 24)) + list(range(end))
    assert sorted(covered) == list(range(24))


def test_keys_go_to_camel_case_all_the_way_down():
    assert camel({"previous_viewed": 1, "dishes": [{"matching_dishes": 2}]}) == {
        "previousViewed": 1,
        "dishes": [{"matchingDishes": 2}],
    }
