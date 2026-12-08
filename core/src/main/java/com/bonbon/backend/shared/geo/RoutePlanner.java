package com.bonbon.backend.shared.geo;

import java.util.List;

/** Roads between points. Implementations throw {@link GeocodingUnavailableException} when the provider cannot answer. */
public interface RoutePlanner {

    record Point(double lat, double lng) {
    }

    /** {@code path} is the road as points from start to end; empty unless asked for. */
    record Route(double distanceKm, double durationMinutes, List<Point> path) {

        public Route(double distanceKm, double durationMinutes) {
            this(distanceKm, durationMinutes, List.of());
        }
    }

    /** {@code order} lists the stops by their index in the request, in the order to visit them; the first stop stays first. */
    record Tour(List<Integer> order, double distanceKm, double durationMinutes) {
    }

    /** The best way there first, then any alternatives. */
    default List<Route> routes(Point from, Point to) {
        return routes(from, to, false);
    }

    /** Like {@link #routes(Point, Point)}; with {@code withPath} each route also carries its shape to draw on a map. */
    List<Route> routes(Point from, Point to, boolean withPath);

    /** The order of visiting that shortens the trip, starting at the first stop and not coming back. */
    Tour optimize(List<Point> stops);
}
