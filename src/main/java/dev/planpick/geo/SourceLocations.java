package dev.planpick.geo;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.domain.GeoPoint;
import dev.planpick.geo.GeoSearchService.Location;
import dev.planpick.place.NameMatcher;
import dev.planpick.route.Distance;
import dev.planpick.sns.Candidate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/** 원문에 직접 적힌 지도 핀과 번지를 상호 검색보다 우선한다. 검색에 실패하면 기존 경로를 사용한다. */
@Component
public final class SourceLocations {
    private record Reference(String country, String name, String area, String address,
                             String source, String url, String checked) {}

    private final GoogleMapLinks links;
    private final JapaneseAddressLookup japan;
    private final List<Reference> references;

    public SourceLocations(GoogleMapLinks links, JapaneseAddressLookup japan, ObjectMapper mapper) throws IOException {
        this.links = links;
        this.japan = japan;
        try (var data = new ClassPathResource("data/verified-addresses.json").getInputStream()) {
            references = List.of(mapper.readValue(data, Reference[].class));
        }
    }

    public Optional<Location> locate(Candidate c, String country, GeoPoint lodging) {
        var pin = c.sources().stream().map(Candidate.SourceRef::mapUrl)
                .filter(url -> !url.isBlank()).distinct().limit(2)
                .flatMap(url -> links.resolve(url, country).stream()).filter(p -> near(p, lodging)).findFirst();
        if (pin.isPresent()) return pin.map(this::withVerifiedAddress);
        if ("JP".equals(country) && !c.areaHint().isBlank()) {
            return japan.locate(c.areaHint()).filter(p -> near(p, lodging));
        }
        return Optional.empty();
    }

    private static boolean near(Location p, GeoPoint lodging) {
        return Distance.km(lodging, new GeoPoint(p.lat(), p.lon())) <= 100;
    }

    /** 보조 주소 자료는 좌표를 만들지 않는다. 지도에서 확인한 현지 상호와 행정구역이 모두 일치해야 사용한다. */
    Location withVerifiedAddress(Location pin) {
        if (!pin.address().endsWith(" 일대") || pin.name().isBlank()) return pin;
        String area = pin.address().replaceFirst(" 일대$", "").replaceAll("\\s+", "");
        var matches = references.stream()
                .filter(r -> pin.countryCode().equals(r.country()) && r.area().equals(area))
                .filter(r -> NameMatcher.normalize(r.name()).equals(NameMatcher.normalize(pin.name()))).toList();
        if (matches.size() != 1) return pin;
        var address = matches.getFirst();
        return new Location(pin.name(), address.address(), pin.lat(), pin.lon(), pin.countryCode(),
                address.source() + " · " + address.checked(), pin.timezone(), pin.approximate(), address.url());
    }
}
