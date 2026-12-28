package com.shifttracker.app.tracking

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PhotonTest {

    private fun answer(properties: String) = """{"type":"FeatureCollection","features":[
        {"type":"Feature","properties":{$properties},
         "geometry":{"type":"Point","coordinates":[13.4045600,52.5198700]}}]}"""

    @Test
    fun `a cafe keeps its name, address and position`() {
        val places = Photon.parse(
            answer(
                """"osm_type":"N","osm_key":"amenity","osm_value":"cafe","name":"Cafe Example",
                "street":"Hauptstraße","housenumber":"41","postcode":"12345","city":"Musterstadt",
                "country":"Deutschland","extent":[1.0,2.0]""",
            ),
        )
        assertThat(places).containsExactly(
            FoundPlace(
                name = "Cafe Example",
                address = "Hauptstraße 41, 12345 Musterstadt, Deutschland",
                latitude = 52.5198700,
                longitude = 13.4045600,
            ),
        )
    }

    @Test
    fun `a street or town is an address, not the name of a workplace`() {
        val street = Photon.parse(
            answer(""""osm_key":"highway","name":"Hauptstraße","city":"Musterstadt""""),
        )!!.single()
        assertThat(street.name).isNull()
        assertThat(street.address).isEqualTo("Hauptstraße, Musterstadt")
    }

    @Test
    fun `a house without a name is an address`() {
        val house = Photon.parse(
            answer(""""osm_key":"building","street":"Hauptstraße","housenumber":"41""""),
        )!!.single()
        assertThat(house.name).isNull()
        assertThat(house.address).isEqualTo("Hauptstraße 41")
    }

    @Test
    fun `nothing found differs from an unreadable answer`() {
        assertThat(Photon.parse("""{"features":[]}""")).isEmpty()
        assertThat(Photon.parse("<html>busy</html>")).isNull()
    }

    @Test
    fun `the request is escaped and gives the position only roughly`() {
        assertThat(Photon.url("Café & Bar", 52.51987, 13.40456)).isEqualTo(
            "https://photon.komoot.io/api/?limit=8&q=Caf%C3%A9+%26+Bar&lat=52.52&lon=13.40&zoom=14",
        )
        assertThat(Photon.url("Rewe", null, null)).doesNotContain("lat")
    }
}
