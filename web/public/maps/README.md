# Warsaw demo map

`warsaw.geojson` contains selected OpenStreetMap ways around central Warsaw and Mokotów, extracted on 7 December 2026. The geometry is a partial snapshot intended to orient renters near the fictional demo listings.

© [OpenStreetMap contributors](https://www.openstreetmap.org/copyright). The data is available under the [Open Database License 1.0](https://opendatacommons.org/licenses/odbl/1-0/).

The source was the [OpenStreetMap map API](https://api.openstreetmap.org/api/0.6/map?bbox=21.010,52.246,21.017,52.252), using the following bounding boxes in west, south, east, north order:

- 21.010, 52.246, 21.017, 52.252
- 21.015, 52.243, 21.023, 52.254
- 21.022, 52.237, 21.033, 52.245
- 21.016, 52.191, 21.027, 52.200
- 21.003, 52.240, 21.012, 52.248
- 21.009, 52.233, 21.019, 52.242
- 21.014, 52.237, 21.024, 52.245
- 21.017, 52.219, 21.026, 52.229

The extract keeps major roads, named local streets, named parks and gardens, river centerlines, and simple water polygons. Ways were deduplicated and coordinates rounded to five decimal places. Only names and rendering categories are kept with the geometry.
