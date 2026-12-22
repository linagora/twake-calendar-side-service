/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                         *
 *  https://linagora.com                                            *
 *                                                                  *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                                      *
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 *                                                                  *
 *  This program is distributed in the hope that it will be         *
 *  useful, but WITHOUT ANY WARRANTY; without even the implied      *
 *  warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR         *
 *  PURPOSE. See the GNU Affero General Public License for          *
 *  more details.                                                   *
 ********************************************************************/

package com.linagora.calendar.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.apache.james.core.MailAddress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.linagora.calendar.storage.AddressBookURL;
import com.linagora.calendar.storage.OpenPaaSId;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteDocument;
import com.linagora.calendar.storage.contactautocomplete.ContactCollection.AddressBookContactCollection;
import com.linagora.calendar.storage.contactautocomplete.ContactId;

class VCardContactAutocompleteDocumentFactoryTest {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final AddressBookContactCollection COLLECTION = new AddressBookContactCollection(
        new OpenPaaSId("owner-domain"), new AddressBookURL(new OpenPaaSId("owner"), "book"));

    @Test
    void shouldCaptureFullNameAndStructuredNames() throws Exception {
        ContactAutocompleteDocument document = from(card("""
            FN:Dr. Jane Doe
            N:Doe;Jane;Middle;Dr.;Jr.
            EMAIL:jane@example.com
            """));

        assertThat(document.displayName()).contains("Dr. Jane Doe");
        assertThat(document.firstname()).contains("Jane");
        assertThat(document.surname()).contains("Doe");
    }

    @ParameterizedTest
    @ValueSource(strings = {"N:Doe;Jane;;;", "FN:\nN:Doe;Jane;;;"})
    void shouldFallBackToGivenAndFamilyNamesWhenFormattedNameIsMissingOrEmpty(String properties) throws Exception {
        ContactAutocompleteDocument document = from(card(properties));

        assertThat(document.displayName()).contains("Jane Doe");
        assertThat(document.firstname()).contains("Jane");
        assertThat(document.surname()).contains("Doe");
    }

    @Test
    void shouldFallBackToGivenNameAlone() throws Exception {
        ContactAutocompleteDocument document = from(card("N:;Jane;;;"));

        assertThat(document.displayName()).contains("Jane");
        assertThat(document.firstname()).contains("Jane");
        assertThat(document.surname()).isEmpty();
    }

    @Test
    void shouldFallBackToFamilyNameAlone() throws Exception {
        ContactAutocompleteDocument document = from(card("N:Doe;;;;"));

        assertThat(document.displayName()).contains("Doe");
        assertThat(document.firstname()).isEmpty();
        assertThat(document.surname()).contains("Doe");
    }

    @Test
    void shouldAllowContactWithoutName() throws Exception {
        ContactAutocompleteDocument document = from(card("EMAIL:jane@example.com"));

        assertThat(document.displayName()).isEmpty();
        assertThat(document.firstname()).isEmpty();
        assertThat(document.surname()).isEmpty();
    }

    @Test
    void shouldTrimNamesWithoutChangingInternalWhitespace() throws Exception {
        ContactAutocompleteDocument document = from(card("FN:  Jane  Doe  \nN: Doe ; Jane ;Middle;Dr.;Jr.\nEMAIL:jane@example.com"));

        assertThat(document.displayName()).contains("Jane  Doe");
        assertThat(document.firstname()).contains("Jane");
        assertThat(document.surname()).contains("Doe");
    }

    @Test
    void shouldFallBackToTrimmedStructuredNamesWhenFormattedNameIsWhitespace() throws Exception {
        ContactAutocompleteDocument document = from(card("FN: \t \nN: Doe ; Jane ;;;"));

        assertThat(document.displayName()).contains("Jane Doe");
        assertThat(document.firstname()).contains("Jane");
        assertThat(document.surname()).contains("Doe");
    }

    @ParameterizedTest
    @ValueSource(strings = {"FN:\nN:;;;;", "FN: \t \nN: ; ;Middle;Dr.;Jr."})
    void shouldNotUseAdditionalNamesPrefixesOrSuffixesAsGivenOrFamilyNames(String properties) throws Exception {
        ContactAutocompleteDocument document = from(card(properties));

        assertThat(document.displayName()).isEmpty();
        assertThat(document.firstname()).isEmpty();
        assertThat(document.surname()).isEmpty();
    }

    @Test
    void shouldNormalizeUnicodeNamesToNfcWithoutRemovingAccentsOrChangingCase() throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Ce\u0301line Dupre\u0301\nN:Dupre\u0301;Ce\u0301line;;;"));

        assertThat(document.displayName()).contains("Céline Dupré");
        assertThat(document.firstname()).contains("Céline");
        assertThat(document.surname()).contains("Dupré");
    }

    @Test
    void shouldUnescapeVCardNamePunctuation() throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Jane\\, Doe\\; Esq.\nN:Do\\;e;Ja\\,ne;;;"));

        assertThat(document.displayName()).contains("Jane, Doe; Esq.");
        assertThat(document.firstname()).contains("Ja,ne");
        assertThat(document.surname()).contains("Do;e");
    }

    @Test
    void shouldKeepFilenameRatherThanVCardUidAndRetainResolvedDomainForForeignEmails() throws Exception {
        ContactAutocompleteDocument document = from(card("""
            UID:different-vcard-uid
            FN:Jane Doe
            EMAIL:jane@foreign.example
            """));

        assertThat(document.contactId()).isEqualTo(new ContactId("resource-file.vcf"));
        assertThat(document.collection()).isEqualTo(COLLECTION);
        assertThat(document.collection().domainId()).isEqualTo(new OpenPaaSId("owner-domain"));
        assertThat(document.emails()).containsExactly(new MailAddress("jane@foreign.example"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"another.vcf", "Jane Doe.vcf", "liên-hệ%2f.vcf"})
    void shouldTakeIdentityFromTheEventAndResolvedCollectionRatherThanCardProperties(String filename) throws Exception {
        String cardData = card("UID:unrelated-uid\nFN:Jane\nEMAIL:jane@foreign.example");
        ContactIndexingMessage message = ContactIndexingMessage.deserialize(OBJECT_MAPPER.writeValueAsBytes(Map.of(
            "path", "/addressbooks/owner/book/" + filename, "carddata", cardData)));
        AddressBookContactCollection resolvedCollection = new AddressBookContactCollection(new OpenPaaSId("resolved-domain"),
            new AddressBookURL(new OpenPaaSId("resolved-owner"), "resolved-book"));

        ContactAutocompleteDocument document = VCardContactAutocompleteDocumentFactory.from(message, resolvedCollection, cardData);

        assertThat(document.contactId()).isEqualTo(new ContactId(filename));
        assertThat(document.collection()).isEqualTo(resolvedCollection);
        assertThat(document.emails()).containsExactly(new MailAddress("jane@foreign.example"));
    }

    @Test
    void shouldNotRequireUid() throws Exception {
        ContactAutocompleteDocument document = from(card("FN:No UID\nEMAIL:no-uid@example.com"));

        assertThat(document.contactId()).isEqualTo(new ContactId("resource-file.vcf"));
        assertThat(document.emails()).containsExactly(new MailAddress("no-uid@example.com"));
    }

    @Test
    void shouldCaptureEveryValidEmailAndSkipInvalidOnes() throws Exception {
        ContactAutocompleteDocument document = from(card("""
            EMAIL;TYPE=HOME:jane@home.example
            EMAIL;TYPE=WORK:jane@work.example
            EMAIL:mailto:jane@other.example
            EMAIL:MAILTO:jane@uppercase.example
            EMAIL:jane@home.example
            EMAIL:not-an-email
            EMAIL:
            """));

        assertThat(document.emails()).containsExactlyInAnyOrder(
            new MailAddress("jane@home.example"), new MailAddress("jane@work.example"),
            new MailAddress("jane@other.example"), new MailAddress("jane@uppercase.example"));
    }

    @Test
    void shouldTrimEmailsAndDeduplicateAfterRemovingMixedCaseMailtoPrefixes() throws Exception {
        ContactAutocompleteDocument document = from(card("EMAIL:  jane+work@example.com  \n"
            + "EMAIL:MaIlTo:jane+work@example.com\nEMAIL;TYPE=WORK:jane+work@example.com\nFN:Jane"));

        assertThat(document.emails()).containsExactly(new MailAddress("jane+work@example.com"));
    }

    @Test
    void shouldDeduplicateEmailsByCaseInsensitiveStringAndKeepFirstSpelling() throws Exception {
        ContactAutocompleteDocument document = from(card("EMAIL:Jane@Example.com\nEMAIL:jane@example.com\nFN:Jane"));

        assertThat(document.emails()).containsExactly(new MailAddress("Jane@Example.com"));
    }

    @Test
    void shouldKeepContactWhenEveryEmailIsBlankOrInvalid() throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Jane\nEMAIL:not-an-email\nEMAIL: \t \nEMAIL:mailto:"));

        assertThat(document.displayName()).contains("Jane");
        assertThat(document.emails()).isEmpty();
    }

    @Test
    void shouldCaptureGroupedContactProperties() throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Jane\nitem1.EMAIL:jane@example.com\nitem1.TEL:+33612345678"));

        assertThat(document.emails()).containsExactly(new MailAddress("jane@example.com"));
        assertThat(document.phones()).containsExactly("+33612345678");
    }

    @Test
    void shouldCaptureAllPhoneNumbers() throws Exception {
        ContactAutocompleteDocument document = from(card("""
            TEL;TYPE=CELL:+33612345678
            TEL;TYPE=WORK:+33123456789
            TEL;TYPE=HOME:0123456789
            TEL;TYPE=CELL:+33612345678
            TEL:
            """));

        assertThat(document.phones()).containsExactlyInAnyOrder("+33612345678", "+33123456789", "0123456789");
    }

    @Test
    void shouldPreserveTelephoneUriExtensionsAndContexts() throws Exception {
        ContactAutocompleteDocument document = from(card("""
            TEL;VALUE=uri:tel:+33123456789;ext=100
            TEL;VALUE=uri:tel:+33123456789;ext=200
            TEL;VALUE=uri:tel:1234;phone-context=example.com
            TEL;VALUE=uri:tel:+33612345678
            """));

        assertThat(document.phones()).containsExactlyInAnyOrder(
            "+33123456789;ext=100", "+33123456789;ext=200", "1234;phone-context=example.com", "+33612345678");
    }

    @Test
    void shouldTrimAndDeduplicateTextPhonesWithoutReformattingThem() throws Exception {
        ContactAutocompleteDocument document = from(card("TEL;VALUE=text:  +33 (0)1 23-45-67-89  \n"
            + "TEL;VALUE=text:+33 (0)1 23-45-67-89\nTEL;VALUE=text:0123456789\nTEL: \t \nFN:Jane"));

        assertThat(document.phones()).containsExactlyInAnyOrder("+33 (0)1 23-45-67-89", "0123456789");
    }

    @Test
    void shouldDeduplicateEquivalentTextAndUriPhones() throws Exception {
        ContactAutocompleteDocument document = from(card("TEL:+33123456789\nTEL;VALUE=uri:TEL:+33123456789"));

        assertThat(document.phones()).containsExactly("+33123456789");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "sip:jane@example.com",
        "sips:jane@example.com;user=phone",
        "SIP:jane@example.com",
        "urn:example:telephone:jane",
        "https://example.com/call/jane?line=1#work"
    })
    void shouldPreserveValidNonTelTelephoneUris(String uri) throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Jane\nEMAIL:jane@example.com\nTEL;VALUE=uri:" + uri)
            .replace("VERSION:3.0", "VERSION:4.0"));

        assertThat(document.phones()).containsExactly(uri);
        assertThat(document.emails()).containsExactly(new MailAddress("jane@example.com"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-tel-uri", "sip:not a uri", "sip:", "/relative/path", "tel:+33 bad", "sip:jane%ZZ@example.com"})
    void shouldStillRejectMalformedTelephoneUris(String uri) {
        assertThatThrownBy(() -> from(card("FN:Jane\nTEL;VALUE=uri:sip:valid@example.com\nTEL;VALUE=uri:" + uri)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Malformed contact vCard");
    }

    @Test
    void shouldTolerateTelephoneDecodingWarnings() throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Jane\n"
            + "TEL;VALUE=uri;CHARSET=unknown-charset;ENCODING=QUOTED-PRINTABLE:sip:jane@example.com"));

        assertThat(document.displayName()).contains("Jane");
        assertThat(document.phones()).containsExactly("sip:jane@example.com");
    }

    @Test
    void shouldCaptureMatrixSocialProfilesAndImppButIgnoreOtherServices() throws Exception {
        ContactAutocompleteDocument document = from(card("""
            SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:@jane:matrix.example
            SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:@second:matrix.example
            IMPP:matrix:@impp:matrix.example
            SOCIALPROFILE;SERVICE-TYPE=twitter;VALUE=text:@twitter-user
            SOCIALPROFILE;SERVICE-TYPE=skype;VALUE=text:skype-user
            IMPP:xmpp:jane@xmpp.example
            IMPP:skype:skype-user
            """));

        assertThat(document.matrixIds()).containsExactlyInAnyOrder(
            "@jane:matrix.example", "@second:matrix.example", "@impp:matrix.example");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "socialprofile;service-type=MaTrIx;VALUE=text:@jane:matrix.example",
        "SOCIALPROFILE;X-SERVICE-TYPE=matrix;VALUE=text:@jane:matrix.example",
        "SOCIALPROFILE;SERVICE-TYPE=\"matrix\";VALUE=text:@jane:matrix.example",
        "SOCIALPROFILE;SERVICE-TYPE=skype;X-SERVICE-TYPE=matrix;VALUE=text:@jane:matrix.example",
        "SOCIALPROFILE;SERVICE-TYPE=skype,matrix;VALUE=text:@jane:matrix.example",
        "SOCIALPROFILE;SERVICE-TYPE=skype;SERVICE-TYPE=matrix;VALUE=text:@jane:matrix.example",
        "IMPP;SERVICE-TYPE=matrix:matrix:u/jane:matrix.example",
        "IMPP;X-SERVICE-TYPE=MaTrIx:matrix:u/jane:matrix.example"
    })
    void shouldRecognizeMatrixServiceParameterVariants(String property) throws Exception {
        ContactAutocompleteDocument document = from(card(property));

        assertThat(document.matrixIds()).containsExactly("@jane:matrix.example");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SOCIALPROFILE;VALUE=text:@jane:matrix.example",
        "SOCIALPROFILE;VALUE=text:matrix:u/jane:matrix.example",
        "SOCIALPROFILE;SERVICE-TYPE=xmpp;VALUE=text:@jane:matrix.example",
        "IMPP:xmpp:jane@matrix.example",
        "IMPP;SERVICE-TYPE=skype:skype:jane",
        "IMPP;SERVICE-TYPE=matrix:xmpp:jane@matrix.example",
        "IMPP;X-SERVICE-TYPE=matrix:xmpp:jane@matrix.example",
        "X-SOCIALPROFILE;SERVICE-TYPE=matrix:@jane:matrix.example"
    })
    void shouldIgnoreProfilesThatDoNotRepresentMatrixUsers(String property) throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Jane\n" + property));

        assertThat(document.matrixIds()).isEmpty();
    }

    @Test
    void shouldIgnoreBlankMatrixProfilesWithoutLosingValidOnes() throws Exception {
        ContactAutocompleteDocument document = from(card("IMPP:\nIMPP;SERVICE-TYPE=matrix:\n"
            + "SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:\n"
            + "SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text: \t \n"
            + "SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:  @jane:matrix.example  \nFN:Jane"));

        assertThat(document.matrixIds()).containsExactly("@jane:matrix.example");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MATRIX:u/jane:matrix.example?action=chat#ignored", "MaTrIx:@jane:matrix.example"})
    void shouldRecognizeCaseInsensitiveMatrixSchemes(String value) throws Exception {
        ContactAutocompleteDocument document = from(card("IMPP:" + value
            + "\nSOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:" + value));

        assertThat(document.matrixIds()).containsExactly("@jane:matrix.example");
    }

    @ParameterizedTest
    @ValueSource(strings = {"matrix:u/:matrix.example", "matrix:u/jane:", "matrix:u/@jane:matrix.example",
        "matrix:u/jane:matrix.example/extra", "u/jane:matrix.example", "https://matrix.to/#/@jane:matrix.example",
        "matrix:u/jane%ZZ:matrix.example", "matrix:u/jane%:matrix.example", "matrix:u/jane%2:matrix.example"})
    void shouldSkipUnusableMatrixTextProfilesWithoutRejectingValidIdentifiers(String value) throws Exception {
        ContactAutocompleteDocument document = from(card("SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:" + value
            + "\nIMPP:matrix:u/valid:matrix.example\nEMAIL:jane@example.com"));

        assertThat(document.matrixIds()).containsExactly("@valid:matrix.example");
        assertThat(document.emails()).containsExactly(new MailAddress("jane@example.com"));
    }

    @Test
    void shouldDecodeUtf8MatrixUserUris() throws Exception {
        ContactAutocompleteDocument document = from(card("IMPP:matrix:u/jos%C3%A9:matrix.example"));

        assertThat(document.matrixIds()).containsExactly("@josé:matrix.example");
    }

    @Test
    void shouldNormalizeEquivalentMatrixUserRepresentations() throws Exception {
        ContactAutocompleteDocument document = from(card("""
            SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:@jane:matrix.example
            SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:matrix:@jane:matrix.example
            SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:matrix:u/jane:matrix.example?action=chat
            IMPP:matrix:@jane:matrix.example
            IMPP:matrix:u/jane:matrix.example
            IMPP:matrix:u/jane:matrix.example?action=chat#ignored
            IMPP:matrix:u/jane:matrix.example#ignored
            """));

        assertThat(document.matrixIds()).containsExactly("@jane:matrix.example");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "@jane#work:matrix.example|matrix:u/jane%23work:matrix.example",
        "@jane?work:matrix.example|matrix:u/jane%3Fwork:matrix.example"
    })
    void shouldPreserveRawMatrixIdsContainingUriDelimiters(String mxid, String uri) throws Exception {
        ContactAutocompleteDocument document = from(card("SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:" + mxid
            + "\nIMPP:" + uri + "?action=chat#ignored"));

        assertThat(document.matrixIds()).containsExactly(mxid);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "@jane\\;work:matrix.example|@jane;work:matrix.example|matrix:u/jane%3Bwork:matrix.example",
        "@jane\\,work:matrix.example|@jane,work:matrix.example|matrix:u/jane%2Cwork:matrix.example",
        "@jane\\\\work:matrix.example|@jane\\work:matrix.example|matrix:u/jane%5Cwork:matrix.example"
    })
    void shouldUnescapeMatrixSocialProfileText(String escaped, String mxid, String uri) throws Exception {
        ContactAutocompleteDocument document = from(card("SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:" + escaped
            + "\nIMPP:" + uri));

        assertThat(document.matrixIds()).containsExactly(mxid);
    }

    @Test
    void shouldUnescapeMatrixSocialProfileTextExactlyOnce() throws Exception {
        ContactAutocompleteDocument document = from(card("SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:@jane\\\\;work:matrix.example"));

        assertThat(document.matrixIds()).containsExactly("@jane\\;work:matrix.example");
    }

    @Test
    void shouldNotTextUnescapeMatrixSocialProfileUriValues() throws Exception {
        ContactAutocompleteDocument document = from(card("SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=uri:matrix:u/jane%5Cn:matrix.example"));

        assertThat(document.matrixIds()).containsExactly("@jane\\n:matrix.example");
    }

    @Test
    void shouldDecodeMatrixUserComponentsOnceWithoutFormUrlDecoding() throws Exception {
        ContactAutocompleteDocument document = from(card("""
            IMPP:matrix:u/j%61ne%2Bwork:mat%72ix.example%3A8448?action=chat
            IMPP:matrix:u/jane+work:matrix.example%3A8448#ignored
            SOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:@jane+work:matrix.example:8448
            IMPP:matrix:u/jane%252Bwork:matrix.example
            """));

        assertThat(document.matrixIds()).containsExactlyInAnyOrder(
            "@jane+work:matrix.example:8448", "@jane%2Bwork:matrix.example");
    }

    @ParameterizedTest
    @ValueSource(strings = {"matrix:r/room:matrix.example?action=join", "matrix:roomid/room:matrix.example",
        "matrix:roomid/room:matrix.example/e/event", "matrix:e/event:matrix.example",
        "matrix:u/jane:matrix.example/e/event", "matrix:u/jane", "matrix:u/"})
    void shouldNotProjectNonUserMatrixUrisAsMxids(String uri) throws Exception {
        ContactAutocompleteDocument document = from(card("IMPP:" + uri
            + "\nSOCIALPROFILE;SERVICE-TYPE=matrix;VALUE=text:" + uri));

        assertThat(document.matrixIds()).isEmpty();
    }

    @Test
    void shouldAllowNameOnlyContactWithNoIdentifiers() throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Name only"));

        assertThat(document.displayName()).contains("Name only");
        assertThat(document.emails()).isEmpty();
        assertThat(document.phones()).isEmpty();
        assertThat(document.matrixIds()).isEmpty();
    }

    @Test
    void shouldParseTheSuppliedPreviousCardRatherThanTheMessagesCurrentCard() throws Exception {
        String current = card("UID:current-uid\nFN:Current\nN:CurrentFamily;CurrentGiven;;;\nEMAIL:current@example.com\n"
            + "TEL:+33611111111\nIMPP:matrix:u/current:matrix.example");
        String previous = card("UID:previous-uid\nFN:Previous\nN:PreviousFamily;PreviousGiven;;;\nEMAIL:previous@example.com\n"
            + "TEL:+33622222222\nIMPP:matrix:u/previous:matrix.example");
        ContactIndexingMessage message = message(current);

        ContactAutocompleteDocument document = VCardContactAutocompleteDocumentFactory.from(message, COLLECTION, previous);

        assertThat(document.displayName()).contains("Previous");
        assertThat(document.firstname()).contains("PreviousGiven");
        assertThat(document.surname()).contains("PreviousFamily");
        assertThat(document.emails()).containsExactly(new MailAddress("previous@example.com"));
        assertThat(document.phones()).containsExactly("+33622222222");
        assertThat(document.matrixIds()).containsExactly("@previous:matrix.example");
        assertThat(document.contactId()).isEqualTo(message.contactId());
        assertThat(document.collection()).isEqualTo(COLLECTION);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not a vcard"})
    void shouldNotRequireTheMessagesCurrentCardWhenProjectingASuppliedCard(String current) throws Exception {
        ContactAutocompleteDocument document = VCardContactAutocompleteDocumentFactory.from(message(current), COLLECTION,
            card("FN:Previous\nEMAIL:previous@example.com"));

        assertThat(document.displayName()).contains("Previous");
        assertThat(document.emails()).containsExactly(new MailAddress("previous@example.com"));
    }

    @Test
    void shouldRejectInvalidSuppliedCardInsteadOfFallingBackToTheMessagesCurrentCard() throws Exception {
        ContactIndexingMessage message = message(card("FN:Current\nEMAIL:current@example.com"));

        assertThatThrownBy(() -> VCardContactAutocompleteDocumentFactory.from(message, COLLECTION, "not a vcard"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.1", "3.0", "4.0"})
    void shouldProjectSupportedVCardVersions(String version) throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Jane Doe\nN:Doe;Jane;;;\nEMAIL:jane@example.com\n"
            + "TEL;VALUE=text:+33612345678\nIMPP:matrix:u/jane:matrix.example").replace("VERSION:3.0", "VERSION:" + version));

        assertThat(document.displayName()).contains("Jane Doe");
        assertThat(document.firstname()).contains("Jane");
        assertThat(document.surname()).contains("Doe");
        assertThat(document.emails()).containsExactly(new MailAddress("jane@example.com"));
        assertThat(document.phones()).containsExactly("+33612345678");
        assertThat(document.matrixIds()).containsExactly("@jane:matrix.example");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\r\n", "\n", "\r"})
    void shouldAcceptRawLineEndingsMixedCasePropertiesAndOuterWhitespace(String lineEnding) throws Exception {
        String rawCard = " \t" + lineEnding + lineEnding + String.join(lineEnding,
            "begin:vcard", "version:3.0", "fn:Jane Doe", "n:Doe;Jane;;;", "email:jane@example.com", "end:vcard")
            + lineEnding + " \t";

        ContactAutocompleteDocument document = from(rawCard);

        assertThat(document.displayName()).contains("Jane Doe");
        assertThat(document.firstname()).contains("Jane");
        assertThat(document.surname()).contains("Doe");
        assertThat(document.emails()).containsExactly(new MailAddress("jane@example.com"));
    }

    @Test
    void shouldDecodeQuotedPrintableUtf8Names() throws Exception {
        ContactAutocompleteDocument document = from(card("FN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:C=C3=A9line=20Dupr=C3=A9\n"
            + "N;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:Dupr=C3=A9;C=C3=A9line;;;\nEMAIL:celine@example.com"));

        assertThat(document.displayName()).contains("Céline Dupré");
        assertThat(document.firstname()).contains("Céline");
        assertThat(document.surname()).contains("Dupré");
        assertThat(document.emails()).containsExactly(new MailAddress("celine@example.com"));
    }

    @Test
    void shouldUnfoldProjectedProperties() throws Exception {
        ContactAutocompleteDocument document = from("BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Jane \r\n Doe\r\n"
            + "EMAIL:ja\r\n\tne@example.com\r\nTEL:+33612\r\n 345678\r\n"
            + "IMPP:matrix:u/jane:matrix.\r\n example\r\nEND:VCARD\r\n");

        assertThat(document.displayName()).contains("Jane Doe");
        assertThat(document.emails()).containsExactly(new MailAddress("jane@example.com"));
        assertThat(document.phones()).containsExactly("+33612345678");
        assertThat(document.matrixIds()).containsExactly("@jane:matrix.example");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\r\n"})
    void shouldRejectNullOrBlankSuppliedCard(String cardData) throws Exception {
        ContactIndexingMessage message = message(card("FN:Current"));

        assertThatThrownBy(() -> VCardContactAutocompleteDocumentFactory.from(message, COLLECTION, cardData))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Contact vCard must not be blank");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "not a vcard", "BEGIN:VCALENDAR\nVERSION:2.0\nEND:VCALENDAR",
        "BEGIN:VCARD\nVERSION:3.0\nFN:Unclosed card"})
    void shouldRejectInvalidVCard(String cardData) {
        assertThatThrownBy(() -> from(cardData)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {1_048_575, 1_048_576})
    void shouldAcceptCardsWithinTheLengthLimitCountingCharactersRatherThanUtf8Bytes(int length) throws Exception {
        ContactAutocompleteDocument document = from(cardOfLength(length));

        assertThat(document.emails()).containsExactly(new MailAddress("jane@example.com"));
    }

    @Test
    void shouldRejectCardExceedingTheLengthLimit() {
        assertThatThrownBy(() -> from(cardOfLength(1_048_577)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Contact vCard of 1048577 characters exceeds 1048576");
    }

    @Test
    void shouldCheckCardLengthBeforeItsEnvelope() {
        assertThatThrownBy(() -> from("x".repeat(1_048_577)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Contact vCard of 1048577 characters exceeds 1048576");
    }

    @Test
    void shouldApplyTheLengthLimitToTheSuppliedPreviousCard() throws Exception {
        ContactIndexingMessage message = message(card("FN:Current\nEMAIL:current@example.com"));
        String previous = cardOfLength(1_048_577);

        assertThatThrownBy(() -> VCardContactAutocompleteDocumentFactory.from(message, COLLECTION, previous))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Contact vCard of 1048577 characters exceeds 1048576");
    }

    @Test
    void shouldAcceptLabelAndAddressPairsAtTheLimit() throws Exception {
        ContactAutocompleteDocument document = from(card("EMAIL:jane@example.com\n" + "ADR:;;street\n".repeat(100) + "LABEL:street\n".repeat(100)));

        assertThat(document.emails()).containsExactly(new MailAddress("jane@example.com"));
    }

    @Test
    void shouldRejectTooManyLabelAndAddressPairsBeforeParsing() {
        String properties = "ADR:;;street\n".repeat(101) + "LABEL:street\n".repeat(100);

        assertThatThrownBy(() -> from(card(properties)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Contact vCard has 100 LABEL and 101 ADR properties: too costly to parse");
    }

    @Test
    void shouldCountGroupedLabelAndAddressProperties() {
        String properties = "item1.ADR:;;street\n".repeat(101) + "item2.LABEL:street\n".repeat(100);

        assertThatThrownBy(() -> from(card(properties)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Contact vCard has 100 LABEL and 101 ADR properties: too costly to parse");
    }

    @Test
    void shouldCountFoldedLabelAndAddressPropertyNames() {
        String properties = "AD\n R:;;street\n".repeat(101) + "LAB\n EL:street\n".repeat(100);

        assertThatThrownBy(() -> from(card(properties)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Contact vCard has 100 LABEL and 101 ADR properties: too costly to parse");
    }

    @Test
    void shouldProjectARegularGroupedLabelAndAddressCard() throws Exception {
        ContactAutocompleteDocument document = from(card("EMAIL:jane@example.com\nitem1.ADR:;;street\nitem1.LABEL:street"));

        assertThat(document.emails()).containsExactly(new MailAddress("jane@example.com"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "AGENT:BEGIN:VCARD\\nVERSION:3.0\\nFN:Nested\\nEND:VCARD",
        "item1.AGENT:BEGIN:VCARD\\nVERSION:3.0\\nFN:Nested\\nEND:VCARD"
    })
    void shouldRejectAgentPropertiesBeforeParsing(String property) {
        assertThatThrownBy(() -> from(card(property)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Contact vCard with an AGENT property: not parsed");
    }

    @Test
    void shouldIgnoreEmptyBirthdayWarningAndPreserveProjectedProperties() throws Exception {
        ContactAutocompleteDocument document = from(card("""
            FN:Jane Doe
            N:Doe;Jane;;;
            BDAY:
            EMAIL:jane@example.com
            TEL:+33612345678
            IMPP:matrix:u/jane:matrix.example?action=chat
            """));

        assertThat(document.displayName()).contains("Jane Doe");
        assertThat(document.firstname()).contains("Jane");
        assertThat(document.surname()).contains("Doe");
        assertThat(document.emails()).containsExactly(new MailAddress("jane@example.com"));
        assertThat(document.phones()).containsExactly("+33612345678");
        assertThat(document.matrixIds()).containsExactly("@jane:matrix.example");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "FN;CHARSET=unknown-charset;ENCODING=QUOTED-PRINTABLE:Jane=20Doe",
        "N;CHARSET=unknown-charset;ENCODING=QUOTED-PRINTABLE:Doe;Jane;;;",
        "EMAIL;CHARSET=unknown-charset;ENCODING=QUOTED-PRINTABLE:jane@example.com",
        "IMPP:matrix:not a uri",
        "IMPP;SERVICE-TYPE=matrix:@jane:matrix.example",
        "IMPP;X-SERVICE-TYPE=matrix:@jane:matrix.example",
        "SOCIALPROFILE;SERVICE-TYPE=matrix;CHARSET=unknown-charset;ENCODING=QUOTED-PRINTABLE:@jane:matrix.example"
    })
    void shouldTolerateEzVCardWarningsOnProjectedProperties(String property) throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Jane Doe\nBDAY:\n" + property));

        assertThat(document.displayName()).contains("Jane Doe");
    }

    @Test
    void shouldTolerateUnattributedWarningForSkippedMalformedLine() throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Jane Doe\nEMAIL;jane@example.com"));

        assertThat(document.displayName()).contains("Jane Doe");
    }

    @Test
    void shouldRejectMultipleVCardsInsteadOfIndexingOnlyTheFirst() {
        String multipleCards = card("FN:First\nEMAIL:first@example.com") + card("FN:Second\nEMAIL:second@example.com");

        assertThatThrownBy(() -> from(multipleCards)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "VERSION:3.0\nFN:Missing begin\nEND:VCARD",
        "BEGIN:VCARD\nVERSION:3.0\nFN:Missing end",
        "junk\nBEGIN:VCARD\nVERSION:3.0\nFN:Jane\nEND:VCARD",
        "BEGIN:VCARD\nVERSION:3.0\nFN:Jane\nEND:VCARD\njunk",
        "BEGIN:VCARD\nVERSION:3.0\nBEGIN:VCARD\nFN:Nested\nEND:VCARD\nEND:VCARD",
        "BEGIN:VCARD\nVERSION:3.0\nBEGIN:VEVENT\nSUMMARY:Nested\nEND:VEVENT\nEND:VCARD",
        "BEGIN:VCARD\nVERSION:3.0\nFN:Jane\nEND:VCARD\nEND:VCARD",
        "BEGIN:VCARD\nVERSION:3.0\nFN:Jane\nBEGIN:VCARD\nEND:VCARD"
    })
    void shouldRejectIncompleteNestedOrPollutedCardEnvelopes(String rawCard) {
        assertThatThrownBy(() -> from(rawCard))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Expected exactly one complete vCard");
    }

    @ParameterizedTest
    @ValueSource(strings = {"BEGIN:VCARD\nEND:VCARD", "BEGIN:VCARD\nVERSION:3.0\nEND:VCARD"})
    void shouldRejectCompleteButPropertyEmptyCards(String rawCard) {
        assertThatThrownBy(() -> from(rawCard))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Contact vCard must not be empty");
    }

    @Test
    void shouldIgnoreUnprojectedPropertiesAndTheirDecodingWarnings() throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Jane\nEMAIL:jane@example.com\n"
            + "NOTE;CHARSET=unknown-charset;ENCODING=QUOTED-PRINTABLE:Invalid=20encoding\n"
            + "ORG:Company\nX-CUSTOM:custom-value"));

        assertThat(document.displayName()).contains("Jane");
        assertThat(document.emails()).containsExactly(new MailAddress("jane@example.com"));
        assertThat(document.phones()).isEmpty();
        assertThat(document.matrixIds()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"email;CHARSET=unknown-charset;ENCODING=QUOTED-PRINTABLE:jane@example.com",
        "impp:matrix:not a uri", "socialprofile;SERVICE-TYPE=matrix;CHARSET=unknown-charset;ENCODING=QUOTED-PRINTABLE:@jane:matrix.example"})
    void shouldTolerateProjectedPropertyWarningsRegardlessOfPropertyNameCase(String property) throws Exception {
        ContactAutocompleteDocument document = from(card("FN:Jane\n" + property));

        assertThat(document.displayName()).contains("Jane");
    }

    private ContactAutocompleteDocument from(String cardData) throws Exception {
        return VCardContactAutocompleteDocumentFactory.from(message(cardData), COLLECTION, cardData);
    }

    private ContactIndexingMessage message(String cardData) throws Exception {
        return ContactIndexingMessage.deserialize(OBJECT_MAPPER.writeValueAsBytes(Map.of(
            "path", "/addressbooks/owner/book/resource-file.vcf", "carddata", cardData)));
    }

    private String cardOfLength(int length) {
        String prefix = "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Jane\r\nEMAIL:jane@example.com\r\nNOTE:";
        String suffix = "\r\nEND:VCARD\r\n";
        return prefix + "é".repeat(length - prefix.length() - suffix.length()) + suffix;
    }

    private String card(String properties) {
        return "BEGIN:VCARD\r\nVERSION:3.0\r\n" + properties.strip().replace("\n", "\r\n") + "\r\nEND:VCARD\r\n";
    }
}
