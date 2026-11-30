package uk.gov.hmcts.cp.config;

import jakarta.validation.Valid;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonPointer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import uk.gov.hmcts.cp.openapi.model.HearingResultedRequest;
import uk.gov.hmcts.cp.openapi.model.HearingResultedResponse;
import uk.gov.hmcts.cp.openapi.model.NowsDataItems;
import uk.gov.hmcts.cp.openapi.model.PaymentTerms;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The HearingResulted request/response models as the gateway uses them: Bean Validation of the contract's required
 * fields, maxLength/minItems/enum/pattern/maximum bounds (boundary and one over), and JSON round trips of the fields
 * added or renamed for CIMD-3063 (NOWS data), CIMD-4251 (payment terms, Libra v0.8.0) and CIMD-4611 (nowsDataItems
 * optional in the reply). All data is synthetic.
 */
class HearingResultedContractTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Every required field of the request and of its required blocks, nothing optional. */
    private static final String MINIMAL_REQUEST = """
            {"caseUrn":"TST0000001","dateOfHearing":"2031-01-02","courtHearingLocation":"X99ZZ00",
             "defendantDetails":{"prosecutorDefendantId":"TESTDEF001","address1":"1 Test Street"},
             "enforcement":{"prisonSentenceIndicator":"N"},
             "results":[{"resultCode":"TST"}]}""";

    private static final String FULL_PAYMENT_TERMS = """
            {"instalmentFrequency":"F","paymentDueDate":"2031-02-03","instalmentAmount":31.29,"lumpSum":2500.37,
             "paymentCardRequested":"Y","parentToPay":"N","enforcementOverride":"TSTOVR",
             "enforcementOverrideEnforcer":12,"enforcementOverrideLjaCode":3456}""";

    // ---- request: required and optional blocks -------------------------------------------------------------------

    @Test
    void minimal_request_without_payment_terms_or_nows_data_request_should_be_valid() {
        // CIMD-4251 AC2 (LOCAL AMENDMENT): with no payment terms result CP omits paymentTerms entirely
        final HearingResultedRequest request = request(MINIMAL_REQUEST);

        assertThat(request.getPaymentTerms()).isNull();
        assertThat(request.getNowsDataRequest()).isNull();
        assertThat(violations(request)).isEmpty();
    }

    @Test
    void empty_request_should_report_exactly_the_required_fields() {
        final HearingResultedRequest request = new HearingResultedRequest();
        request.setResults(null);

        assertThat(violations(request)).containsExactlyInAnyOrder(
                "caseUrn", "dateOfHearing", "courtHearingLocation", "defendantDetails", "enforcement", "results");
    }

    @Test
    void payment_terms_should_stay_optional_but_be_validated_when_sent() throws Exception {
        // LOCAL AMENDMENT (CIMD-4251) in openapi-spec.yml: a re-copy from an older Libra version would make it required again
        final Method getter = HearingResultedRequest.class.getMethod("getPaymentTerms");

        assertThat(getter.isAnnotationPresent(NotNull.class)).isFalse();
        assertThat(getter.isAnnotationPresent(Valid.class)).isTrue();
    }

    @Test
    void payment_terms_when_sent_should_require_due_date_card_and_parent_to_pay() {
        final HearingResultedRequest request = request(with(MINIMAL_REQUEST, "/paymentTerms", "{\"instalmentFrequency\":\"W\"}"));

        assertThat(violations(request)).containsExactlyInAnyOrder(
                "paymentTerms.paymentDueDate", "paymentTerms.paymentCardRequested", "paymentTerms.parentToPay");
    }

    @Test
    void full_payment_terms_block_should_be_valid() {
        assertThat(violations(request(with(MINIMAL_REQUEST, "/paymentTerms", FULL_PAYMENT_TERMS)))).isEmpty();
    }

    @Test
    void payment_terms_should_use_the_v080_instalment_frequency_name() {
        // Libra renamed PaymentTerms.paymentTerms to instalmentFrequency (v0.6.0; aligned with v0.8.0, CIMD-4251)
        assertThat(PaymentTerms.class).hasDeclaredFields("instalmentFrequency", "paymentDueDate", "instalmentAmount", "lumpSum",
                "paymentCardRequested", "parentToPay", "enforcementOverride", "enforcementOverrideEnforcer",
                "enforcementOverrideLjaCode");
        assertThat(PaymentTerms.class.getDeclaredFields()).extracting(java.lang.reflect.Field::getName).doesNotContain("paymentTerms");
        assertThat(PaymentTerms.InstalmentFrequencyEnum.values()).extracting(PaymentTerms.InstalmentFrequencyEnum::getValue)
                .containsExactly("W", "M", "F");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/paymentTerms/instalmentFrequency", "/paymentTerms/paymentCardRequested", "/paymentTerms/parentToPay",
        "/enforcement/prisonSentenceIndicator"})
    void enum_values_outside_the_contract_should_not_deserialise(final String pointer) {
        // lower case and unknown codes alike: the generated enums match exactly
        for (final String value : List.of("X", "y", "")) {
            final String json = with(with(MINIMAL_REQUEST, "/paymentTerms", FULL_PAYMENT_TERMS), pointer, JSON.writeValueAsString(value));
            assertThatThrownBy(() -> request(json)).as("%s = '%s'", pointer, value).isInstanceOf(JacksonException.class);
        }
    }

    @Test
    void results_should_need_at_least_one_item() {
        final HearingResultedRequest request = request(with(MINIMAL_REQUEST, "/results", "[]"));

        assertThat(violations(request)).containsExactly("results");
    }

    @Test
    void nows_data_request_with_an_empty_items_list_should_be_a_violation() {
        // minItems 1 applies when nowsDataItems is sent (CP omits nowsDataRequest entirely when nothing is requested)
        assertThat(violations(request(with(MINIMAL_REQUEST, "/nowsDataRequest", "{\"nowsDataItems\":[]}"))))
                .containsExactly("nowsDataRequest.nowsDataItems");
    }

    @Test
    void unknown_nows_data_item_name_should_not_deserialise() {
        final String json = with(MINIMAL_REQUEST, "/nowsDataRequest", "{\"nowsDataItems\":[{\"name\":\"Not A Data Item\"}]}");

        assertThatThrownBy(() -> request(json)).isInstanceOf(JacksonException.class);
    }

    @Test
    void nows_data_item_without_name_should_be_a_violation() {
        final HearingResultedRequest request = request(with(MINIMAL_REQUEST, "/nowsDataRequest", "{\"nowsDataItems\":[{}]}"));

        assertThat(violations(request)).singleElement().asString().startsWith("nowsDataRequest.nowsDataItems").endsWith("name");
    }

    // ---- request: maxLength boundaries ----------------------------------------------------------------------------

    @ParameterizedTest(name = "{0} max {1}")
    @CsvSource({
        "/caseUrn, 36",
        "/courtHearingLocation, 7",
        "/defendantDetails/prosecutorDefendantId, 36",
        "/defendantDetails/forename, 35",
        "/defendantDetails/surname, 35",
        "/defendantDetails/workTelephoneNumber, 35",
        "/defendantDetails/homeTelephoneNumber, 35",
        "/defendantDetails/mobileTelephoneNumber, 35",
        "/defendantDetails/address1, 35",
        "/defendantDetails/address5, 35",
        "/defendantDetails/postcode, 8",
        "/defendantDetails/nationalInsuranceNumber, 9",
        "/defendantDetails/organisationName, 35",
        "/employerDetails/employerName, 35",
        "/employerDetails/employerReference, 20",
        "/employerDetails/employerAddress1, 32",
        "/employerDetails/employerAddress5, 32",
        "/employerDetails/employerPostcode, 8",
        "/employerDetails/employerEmailAddress, 76",
        "/employerDetails/employerTelephone, 20",
        "/parentGuardianDetails/parentGuardianOrganisationName, 35",
        "/parentGuardianDetails/parentGuardianAddress1, 35",
        "/parentGuardianDetails/parentGuardianAddress5, 35",
        "/parentGuardianDetails/parentGuardianPostcode, 8",
        "/paymentTerms/enforcementOverride, 6",
        "/enforcement/nextHearingCourtCode, 7",
        "/enforcement/nextHearingReason, 28",
        "/enforcement/accountNotes, 28",
        "/results/0/resultCode, 10"
    })
    void string_fields_should_accept_their_max_length_and_reject_one_more(final String pointer, final int maxLength) {
        final String base = with(with(with(MINIMAL_REQUEST, "/paymentTerms", FULL_PAYMENT_TERMS), "/employerDetails", "{}"),
                "/parentGuardianDetails", "{}");
        // "/results/0/resultCode" -> "results[0].resultCode", "/defendantDetails/postcode" -> "defendantDetails.postcode"
        final String path = pointer.substring(1).replace("/0/", "[0].").replace('/', '.');

        assertThat(violations(request(with(base, pointer, JSON.writeValueAsString("A".repeat(maxLength)))))).as("at max").isEmpty();
        assertThat(violations(request(with(base, pointer, JSON.writeValueAsString("A".repeat(maxLength + 1))))))
                .as("one over").containsExactly(path);
    }

    @Test
    void dates_should_be_iso_calendar_dates() {
        assertThatThrownBy(() -> request(with(MINIMAL_REQUEST, "/dateOfHearing", "\"02/01/2031\""))).isInstanceOf(JacksonException.class);
        assertThatThrownBy(() -> request(with(MINIMAL_REQUEST, "/dateOfHearing", "\"2031-02-30\""))).isInstanceOf(JacksonException.class);
    }

    // ---- request: JSON round trip ---------------------------------------------------------------------------------

    @Test
    void minimal_request_should_serialise_without_absent_optional_blocks() {
        final String json = JSON.writeValueAsString(request(MINIMAL_REQUEST));

        assertThat(JSON.readTree(json)).isEqualTo(JSON.readTree(MINIMAL_REQUEST));
        assertThat(json).doesNotContain("null", "paymentTerms", "nowsDataRequest", "employerDetails", "parentGuardianDetails");
    }

    @Test
    void full_payment_terms_should_round_trip_unchanged() {
        final String json = with(MINIMAL_REQUEST, "/paymentTerms", FULL_PAYMENT_TERMS);
        final HearingResultedRequest request = request(json);

        assertThat(request.getPaymentTerms().getInstalmentFrequency()).isEqualTo(PaymentTerms.InstalmentFrequencyEnum.F);
        assertThat(request.getPaymentTerms().getPaymentDueDate()).isEqualTo(LocalDate.parse("2031-02-03"));
        assertThat(request.getPaymentTerms().getInstalmentAmount()).isEqualByComparingTo(new BigDecimal("31.29"));
        assertThat(request.getPaymentTerms().getLumpSum()).isEqualByComparingTo(new BigDecimal("2500.37"));
        assertThat(JSON.readTree(JSON.writeValueAsString(request))).isEqualTo(JSON.readTree(json));
    }

    @Test
    void payment_terms_with_only_its_required_fields_should_serialise_without_nulls() {
        final String json = JSON.writeValueAsString(request(with(MINIMAL_REQUEST, "/paymentTerms",
                "{\"paymentDueDate\":\"2031-02-03\",\"paymentCardRequested\":\"N\",\"parentToPay\":\"Y\"}")));

        assertThat(JSON.readTree(json).path("paymentTerms")).isEqualTo(
                JSON.readTree("{\"paymentDueDate\":\"2031-02-03\",\"paymentCardRequested\":\"N\",\"parentToPay\":\"Y\"}"));
        assertThat(json).doesNotContain("null");
    }

    @Test
    void nows_data_request_should_round_trip_item_names() {
        final String json = with(MINIMAL_REQUEST, "/nowsDataRequest",
                "{\"nowsDataItems\":[{\"name\":\"Account Terms to Pay\"},{\"name\":\"CT Account Bank Details\"}]}");

        // a set (uniqueItems): the order isn't kept (workflow research.md open item 16), so compare the names only
        final JsonNode items = JSON.readTree(JSON.writeValueAsString(request(json))).path("nowsDataRequest").path("nowsDataItems");
        assertThat(items.valueStream().map(item -> item.path("name").asString()).toList())
                .containsExactlyInAnyOrder("Account Terms to Pay", "CT Account Bank Details");
        assertThat(items.valueStream()).allSatisfy(item -> assertThat(item.propertyNames()).containsExactly("name"));
    }

    // ---- response -------------------------------------------------------------------------------------------------

    @Test
    void response_should_require_only_case_urn_and_timestamp() {
        // LOCAL AMENDMENT (CIMD-4611): nowsDataItems is absent when no NOWS data was requested
        final HearingResultedResponse response = JSON.readValue("{\"caseUrn\":\"TST0000001\",\"timestamp\":\"2031-01-02T10:00:00Z\"}",
                HearingResultedResponse.class);

        assertThat(response.getNowsDataItems()).isNull();
        assertThat(violations(response)).isEmpty();
        assertThat(violations(new HearingResultedResponse())).containsExactlyInAnyOrder("caseUrn", "timestamp");
    }

    @Test
    void response_without_nows_data_items_should_serialise_without_nulls() {
        final String json = JSON.writeValueAsString(new HearingResultedResponse().caseUrn("TST0000001")
                .timestamp(Instant.parse("2031-01-02T10:00:00Z")));

        assertThat(json).doesNotContain("null", "nowsDataItems", "correlationId");
    }

    @Test
    void response_nows_data_items_should_round_trip_their_wire_names() {
        // the snake_case, cymraeg_/english_ and DoB names, incl. the v0.8.0 english_instalmentPaymentPeriod spelling
        final String json = """
                {"caseUrn":"TST0000001","timestamp":"2031-01-02T10:00:00Z","correlationId":"test-correlation-id",
                 "nowsDataItems":{
                   "defendant":{"defName":"Test Debtor","DoB":"01 Jan 1990","daysInDefault":3,
                     "parentGuardian":{"parentToPayFlag":"Y","parentGuardianName":"Test Guardian"}},
                   "offences":{"offence":[{"dateImposed":"02 Jan 2031","offenceCode":"TST001","offenceTitle":"Test offence",
                     "cymraeg_offenceTitle":"Trosedd prawf","impositions":{"imposition":[{"amountImposed":100.5,"amountPaid":0,
                     "impositionBalance":100.5,"cymraeg_impositionText":"Testun"}]},"offenceTotal":100.5}],
                     "accountTotal":100.5,"accountPaid":0},
                   "terms":{"english_due":"03 Feb 2031","english_instalment":"£10.00","english_instalmentPaymentPeriod":"Weekly",
                     "cymraeg_instalmentPaymentPeriod":"Wythnosol"},
                   "accountBalance":100.5,"accountWarrantNumber":"123/31/00001","daysBeforeReleaseWarrant":7,
                   "ctBankDetails":{"ct_account_number":12345678,"ct_sort_code":123456},
                   "accountNumber":"TSTACC001","accountDateImposed":"02 Jan 2031"}}""";

        final HearingResultedResponse response = JSON.readValue(json, HearingResultedResponse.class);

        assertThat(response.getNowsDataItems().getTerms().getEnglishInstalmentPaymentPeriod()).isEqualTo("Weekly");
        assertThat(violations(response)).isEmpty();
        assertThat(JSON.readTree(JSON.writeValueAsString(response))).isEqualTo(JSON.readTree(json));
    }

    @Test
    void response_should_not_carry_the_pre_v080_terms_spelling() {
        assertThat(uk.gov.hmcts.cp.openapi.model.Terms.class.getDeclaredFields()).extracting(java.lang.reflect.Field::getName)
                .contains("englishInstalmentPaymentPeriod").doesNotContain("englishInstalmetPaymentPeriod");
    }

    @Test
    void ct_bank_details_and_warrant_number_should_be_bounded() {
        final NowsDataItems items = JSON.readValue("""
                {"ctBankDetails":{"ct_account_number":100000000,"ct_sort_code":1000000},"accountWarrantNumber":"12/31/00001"}""",
                NowsDataItems.class);

        assertThat(violations(items)).containsExactlyInAnyOrder("ctBankDetails.ctAccountNumber", "ctBankDetails.ctSortCode",
                "accountWarrantNumber");
    }

    // ---- helpers --------------------------------------------------------------------------------------------------

    private static HearingResultedRequest request(final String json) {
        return JSON.readValue(json, HearingResultedRequest.class);
    }

    /** The JSON with the value (itself JSON) set at the pointer; the parent object or array must exist. */
    private static String with(final String json, final String pointer, final String value) {
        final ObjectNode root = (ObjectNode) JSON.readTree(json);
        final JsonPointer path = JsonPointer.compile(pointer);
        final JsonNode parent = root.at(path.head());
        final JsonNode node = JSON.readTree(value);
        if (parent instanceof ObjectNode object) {
            object.set(path.last().getMatchingProperty(), node);
        } else if (parent instanceof tools.jackson.databind.node.ArrayNode array) {
            array.set(path.last().getMatchingIndex(), node);
        } else {
            throw new IllegalArgumentException("No object or array at " + path.head());
        }
        return root.toString();
    }

    private static List<String> violations(final Object model) {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validate(model).stream()
                    .map(violation -> violation.getPropertyPath().toString())
                    .toList();
        }
    }
}
