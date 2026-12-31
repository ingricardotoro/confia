package com.confia.collections.web;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/**
 * Reads a JSON integer and nothing else. The default reader truncates {@code 1.9} to {@code 1} and turns the text
 * {@code "21"} into {@code 21}, so the grace days of a rule could be stored as a number nobody typed. A fraction, an
 * exponent, a string or a boolean is refused as a malformed body ({@code 400 validation-failed}), and so is an integer
 * outside {@code long}.
 */
final class StrictWholeNumberDeserializer extends ValueDeserializer<Long> {

    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
            return (Long) context.handleUnexpectedToken(Long.class, parser);
        }
        return parser.getLongValue();
    }
}
