package com.bookie.datalifecycle.restore;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.h2.util.ScriptReader;

/**
 * Validates legacy plaintext H2 {@code SCRIPT TO} SQL backups before {@code RunScript.execute} runs
 * them, blocking H2 code-execution, file-access, external-link, and serializer constructs while
 * permitting genuine Bookie V1–V21 schema and data dumps.
 */
public final class LegacySqlSafetyValidator {

  private static final String ALLOWED_TRIGGER_CLASS =
      "com.bookie.catalog.reportpolicy.infrastructure.NonOverlappingReportingProfileAssignmentTrigger";

  private static final String ALLOWED_COMBINE_CLOB_TARGET =
      "org.h2.command.dml.ScriptCommand.combineClob";
  private static final String ALLOWED_COMBINE_BLOB_TARGET =
      "org.h2.command.dml.ScriptCommand.combineBlob";

  private static final Set<String> FORBIDDEN_IDENTIFIERS =
      Set.of(
          "RUNSCRIPT",
          "LINK_SCHEMA",
          "CSVREAD",
          "CSVWRITE",
          "FILE_READ",
          "FILE_WRITE",
          "DB_OBJECT_SQL",
          "DATABASE_EVENT_LISTENER",
          "JAVA_OBJECT_SERIALIZER",
          "JAVA_OBJECT",
          "OTHER",
          "ENGINE",
          "EXECUTE",
          "EXEC",
          "PREPARE",
          "DEALLOCATE",
          "BUILTIN_ALIAS_OVERRIDE",
          "AUTHENTICATOR",
          "NON_KEYWORDS");

  private static final Set<String> LARGE_OBJECT_PREFIXES =
      Set.of("CHARACTER", "CHAR", "NCHAR", "BINARY");

  private static final Set<String> CREATE_MODIFIERS =
      Set.of(
          "OR",
          "REPLACE",
          "FORCE",
          "PUBLIC",
          "LOCAL",
          "GLOBAL",
          "TEMP",
          "TEMPORARY",
          "CACHED",
          "MEMORY");

  private static final Set<String> SCRIPT_COMMAND_FOLLOWERS =
      Set.of(
          "TO",
          "SIMPLE",
          "NODATA",
          "NOPASSWORDS",
          "NOSETTINGS",
          "NOVERSION",
          "DROP",
          "BLOCKSIZE",
          "COLUMNS",
          "SCHEMA",
          "TABLE");

  private LegacySqlSafetyValidator() {}

  public static void validate(Path sqlFile) throws IOException {
    try (Reader reader = Files.newBufferedReader(sqlFile, StandardCharsets.UTF_8)) {
      validate(reader);
    }
  }

  public static void validate(Reader reader) throws IOException {
    try (ScriptReader scriptReader = new ScriptReader(reader)) {
      scriptReader.setSkipRemarks(false);
      String statement;
      while ((statement = scriptReader.readStatement()) != null) {
        List<SqlToken> tokens = tokenize(statement);
        if (!tokens.isEmpty()) {
          validateStatement(tokens);
        }
      }
    }
  }

  private static void validateStatement(List<SqlToken> tokens) throws IOException {
    int allowedTriggerCallIndex = -1;
    SqlToken first = tokens.getFirst();
    if (first.isIdentifier("SCRIPT") || first.isIdentifier("BACKUP")) {
      throw unsafe("Disallowed H2 command: " + first.upperValue());
    }

    for (int i = 0; i < tokens.size(); i++) {
      SqlToken token = tokens.get(i);
      if (token.kind() != Kind.IDENTIFIER) {
        continue;
      }
      String upper = token.upperValue();
      if (FORBIDDEN_IDENTIFIERS.contains(upper)) {
        throw unsafe("Disallowed H2 identifier or function: " + upper);
      }
      if ("OBJECT".equals(upper) && !isStandardLargeObjectType(tokens, i)) {
        throw unsafe("Disallowed H2 OBJECT type or identifier");
      }
      if ("U".equals(upper)
          && i + 2 < tokens.size()
          && tokens.get(i + 1).isSymbol("&")
          && (tokens.get(i + 2).kind() == Kind.STRING_LITERAL
              || tokens.get(i + 2).kind() == Kind.IDENTIFIER)) {
        throw unsafe("Unicode-escaped SQL literals or identifiers are not permitted");
      }
      if ("BACKUP".equals(upper) && i + 1 < tokens.size() && tokens.get(i + 1).isIdentifier("TO")) {
        throw unsafe("Disallowed H2 BACKUP TO statement");
      }
      if ("SCRIPT".equals(upper)
          && i + 1 < tokens.size()
          && tokens.get(i + 1).kind() == Kind.IDENTIFIER
          && SCRIPT_COMMAND_FOLLOWERS.contains(tokens.get(i + 1).upperValue())) {
        throw unsafe("Disallowed H2 SCRIPT command");
      }
      if ("CREATE".equals(upper) || "DECLARE".equals(upper)) {
        allowedTriggerCallIndex = validateCreate(tokens, i, allowedTriggerCallIndex);
      }
    }

    for (int i = 0; i < tokens.size(); i++) {
      if (tokens.get(i).isIdentifier("CALL") && i != allowedTriggerCallIndex) {
        throw unsafe("Disallowed H2 CALL construct");
      }
    }
  }

  private static boolean isStandardLargeObjectType(List<SqlToken> tokens, int objectIndex) {
    return objectIndex >= 2
        && tokens.get(objectIndex - 1).isIdentifier("LARGE")
        && tokens.get(objectIndex - 2).kind() == Kind.IDENTIFIER
        && LARGE_OBJECT_PREFIXES.contains(tokens.get(objectIndex - 2).upperValue());
  }

  private static int validateCreate(
      List<SqlToken> tokens, int createIndex, int currentAllowedTriggerCallIndex)
      throws IOException {
    int idx = createIndex + 1;
    while (idx < tokens.size()
        && tokens.get(idx).kind() == Kind.IDENTIFIER
        && CREATE_MODIFIERS.contains(tokens.get(idx).upperValue())) {
      idx++;
    }
    if (idx >= tokens.size() || tokens.get(idx).kind() != Kind.IDENTIFIER) {
      return currentAllowedTriggerCallIndex;
    }
    String objectType = tokens.get(idx).upperValue();
    return switch (objectType) {
      case "AGGREGATE" -> throw unsafe("Disallowed H2 CREATE AGGREGATE statement");
      case "LINKED" -> throw unsafe("Disallowed H2 CREATE LINKED TABLE statement");
      case "ALIAS" -> {
        validateCreateAlias(tokens, createIndex, idx);
        yield currentAllowedTriggerCallIndex;
      }
      case "TRIGGER" -> {
        if (currentAllowedTriggerCallIndex != -1) {
          throw unsafe("Multiple CREATE TRIGGER clauses in a single statement are not permitted");
        }
        yield validateCreateTrigger(tokens, createIndex, idx);
      }
      default -> currentAllowedTriggerCallIndex;
    };
  }

  private static void validateCreateAlias(List<SqlToken> tokens, int createIndex, int aliasIndex)
      throws IOException {
    if (createIndex != 0) {
      throw unsafe("Nested CREATE ALIAS is not permitted");
    }
    for (int i = 1; i < aliasIndex; i++) {
      if (!tokens.get(i).isIdentifier("FORCE")) {
        throw unsafe("Disallowed CREATE ALIAS modifier: " + tokens.get(i).upperValue());
      }
    }
    int idx = aliasIndex + 1;
    if (idx + 2 < tokens.size()
        && tokens.get(idx).isIdentifier("IF")
        && tokens.get(idx + 1).isIdentifier("NOT")
        && tokens.get(idx + 2).isIdentifier("EXISTS")) {
      idx += 3;
    }
    // Optional schema qualifier such as PUBLIC.SYSTEM_COMBINE_CLOB
    if (idx + 2 < tokens.size()
        && tokens.get(idx).isIdentifier("PUBLIC")
        && tokens.get(idx + 1).isSymbol(".")) {
      idx += 2;
    }
    if (idx >= tokens.size() || tokens.get(idx).kind() != Kind.IDENTIFIER) {
      throw unsafe("Invalid CREATE ALIAS name");
    }
    String aliasName = tokens.get(idx).upperValue();
    idx++;
    if (idx >= tokens.size() || !tokens.get(idx).isIdentifier("FOR")) {
      throw unsafe("Disallowed CREATE ALIAS syntax (AS source blocks are forbidden)");
    }
    idx++;
    if (idx != tokens.size() - 1) {
      throw unsafe("Unexpected trailing tokens in CREATE ALIAS");
    }
    SqlToken targetToken = tokens.get(idx);
    String target =
        targetToken.kind() == Kind.STRING_LITERAL || targetToken.kind() == Kind.IDENTIFIER
            ? targetToken.rawValue()
            : "";
    boolean validClob =
        "SYSTEM_COMBINE_CLOB".equals(aliasName) && ALLOWED_COMBINE_CLOB_TARGET.equals(target);
    boolean validBlob =
        "SYSTEM_COMBINE_BLOB".equals(aliasName) && ALLOWED_COMBINE_BLOB_TARGET.equals(target);
    if (!validClob && !validBlob) {
      throw unsafe("Disallowed H2 CREATE ALIAS target: " + aliasName);
    }
  }

  private static int validateCreateTrigger(List<SqlToken> tokens, int createIndex, int triggerIndex)
      throws IOException {
    if (createIndex != 0) {
      throw unsafe("Nested CREATE TRIGGER is not permitted");
    }
    int callIndex = -1;
    for (int i = triggerIndex + 1; i < tokens.size(); i++) {
      SqlToken token = tokens.get(i);
      if (token.isIdentifier("AS")) {
        throw unsafe("Disallowed H2 CREATE TRIGGER ... AS source block");
      }
      if (token.isIdentifier("CALL")) {
        if (callIndex != -1) {
          throw unsafe("Multiple CALL clauses in CREATE TRIGGER are not permitted");
        }
        callIndex = i;
      }
    }
    if (callIndex == -1 || callIndex + 1 != tokens.size() - 1) {
      throw unsafe("CREATE TRIGGER must end with CALL '<AllowedClassName>'");
    }
    SqlToken classLiteral = tokens.get(callIndex + 1);
    if (classLiteral.kind() != Kind.STRING_LITERAL
        || !ALLOWED_TRIGGER_CLASS.equals(classLiteral.rawValue())) {
      throw unsafe("Disallowed H2 CREATE TRIGGER class target");
    }
    return callIndex;
  }

  private static List<SqlToken> tokenize(String sql) throws IOException {
    List<SqlToken> tokens = new ArrayList<>();
    int length = sql.length();
    int i = 0;
    while (i < length) {
      int cp = sql.codePointAt(i);
      if (cp <= ' ' || Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
        i += Character.charCount(cp);
        continue;
      }
      char ch = sql.charAt(i);
      if (ch == ';') {
        throw unsafe("Unquoted statement separator inside statement is not permitted");
      }
      if ((ch == '-' && i + 1 < length && sql.charAt(i + 1) == '-')
          || (ch == '/' && i + 1 < length && sql.charAt(i + 1) == '/')) {
        i += 2;
        while (i < length && sql.charAt(i) != '\n' && sql.charAt(i) != '\r') {
          i++;
        }
        continue;
      }
      if (ch == '/' && i + 1 < length && sql.charAt(i + 1) == '*') {
        i = skipNestedBlockComment(sql, i + 2);
        continue;
      }
      if (ch == '$' && i + 1 < length && sql.charAt(i + 1) == '$') {
        throw unsafe("Dollar-quoted SQL blocks ($$) are not permitted in legacy backups");
      }
      if (ch == '[' || ch == ']') {
        throw unsafe("Bracket-quoted SQL identifiers are not permitted in legacy backups");
      }
      if ((ch == 'u' || ch == 'U')
          && i + 2 < length
          && sql.charAt(i + 1) == '&'
          && (sql.charAt(i + 2) == '\'' || sql.charAt(i + 2) == '"')) {
        throw unsafe("Unicode-escaped SQL literals or identifiers are not permitted");
      }
      if (ch == '\'') {
        ParsedQuoted literal = readQuoted(sql, i, '\'', "string literal");
        tokens.add(new SqlToken(Kind.STRING_LITERAL, "", literal.value()));
        i = literal.nextIndex();
        continue;
      }
      if (ch == '"') {
        ParsedQuoted identifier = readQuoted(sql, i, '"', "double-quoted identifier");
        tokens.add(
            new SqlToken(
                Kind.IDENTIFIER, identifier.value().toUpperCase(Locale.ROOT), identifier.value()));
        i = identifier.nextIndex();
        continue;
      }
      if (ch == '`') {
        ParsedQuoted identifier = readQuoted(sql, i, '`', "backtick-quoted identifier");
        String val = identifier.value();
        if (val.indexOf(';') >= 0
            || val.indexOf('\'') >= 0
            || val.indexOf('"') >= 0
            || val.indexOf('$') >= 0
            || val.contains("--")
            || val.contains("//")
            || val.contains("/*")) {
          throw unsafe(
              "Quotes, dollar signs, or statement/comment delimiters inside backtick identifiers are forbidden");
        }
        tokens.add(new SqlToken(Kind.IDENTIFIER, val.toUpperCase(Locale.ROOT), val));
        i = identifier.nextIndex();
        continue;
      }
      if (Character.isLetter(ch) || ch == '_') {
        int start = i;
        i++;
        while (i < length) {
          char next = sql.charAt(i);
          if (Character.isLetterOrDigit(next) || next == '_' || next == '$') {
            i++;
          } else {
            break;
          }
        }
        String word = sql.substring(start, i);
        tokens.add(new SqlToken(Kind.IDENTIFIER, word.toUpperCase(Locale.ROOT), word));
        continue;
      }
      if (Character.isDigit(ch)) {
        int start = i;
        i++;
        while (i < length && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '.')) {
          i++;
        }
        tokens.add(new SqlToken(Kind.SYMBOL, sql.substring(start, i), sql.substring(start, i)));
        continue;
      }
      tokens.add(new SqlToken(Kind.SYMBOL, String.valueOf(ch), String.valueOf(ch)));
      i++;
    }
    return tokens;
  }

  private static int skipNestedBlockComment(String sql, int startAfterOpen) throws IOException {
    int depth = 1;
    int i = startAfterOpen;
    int length = sql.length();
    while (i < length && depth > 0) {
      char ch = sql.charAt(i);
      if (ch == '/' && i + 1 < length && sql.charAt(i + 1) == '*') {
        depth++;
        i += 2;
      } else if (ch == '*' && i + 1 < length && sql.charAt(i + 1) == '/') {
        depth--;
        i += 2;
      } else {
        i++;
      }
    }
    if (depth != 0) {
      throw unsafe("Unterminated block comment in legacy SQL backup");
    }
    return i;
  }

  private static ParsedQuoted readQuoted(String sql, int openIndex, char quote, String label)
      throws IOException {
    StringBuilder value = new StringBuilder();
    int i = openIndex + 1;
    int length = sql.length();
    while (i < length) {
      char ch = sql.charAt(i);
      if (ch == quote) {
        if (i + 1 < length && sql.charAt(i + 1) == quote) {
          value.append(quote);
          i += 2;
        } else {
          return new ParsedQuoted(value.toString(), i + 1);
        }
      } else {
        value.append(ch);
        i++;
      }
    }
    throw unsafe("Unterminated " + label + " in legacy SQL backup");
  }

  private static IOException unsafe(String reason) {
    return new IOException("Unsafe SQL rejected in legacy backup: " + reason);
  }

  private enum Kind {
    IDENTIFIER,
    STRING_LITERAL,
    SYMBOL
  }

  private record ParsedQuoted(String value, int nextIndex) {}

  private record SqlToken(Kind kind, String upperValue, String rawValue) {
    boolean isIdentifier(String expectedUpper) {
      return kind == Kind.IDENTIFIER && expectedUpper.equals(upperValue);
    }

    boolean isSymbol(String expected) {
      return kind == Kind.SYMBOL && expected.equals(rawValue);
    }
  }
}
