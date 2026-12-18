package com.foobar.rewrite;

import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JContainer;
import org.openrewrite.java.tree.JLeftPadded;
import org.openrewrite.java.tree.JRightPadded;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.Space;
import org.openrewrite.java.tree.Statement;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.Markers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts safe dynamic URL construction in {@code RestTemplate} invocations (string concatenation,
 * {@code String.format()}, {@code .formatted()}, and simple {@code UriComponentsBuilder} chains)
 * into low-cardinality URI templates with varargs, while flagging unsafe patterns (pre-built
 * {@code URI}/{@code RequestEntity}, {@code URLEncoder}, {@code .encode()}, non-simple format
 * specifiers, conditional builders, or opaque expressions) for manual review.
 */
public class UseRestTemplateUriTemplate extends Recipe {

    private static final String REST_TEMPLATE_FQN = "org.springframework.web.client.RestTemplate";
    private static final String URI_FQN = "java.net.URI";
    private static final String REQUEST_ENTITY_FQN = "org.springframework.http.RequestEntity";
    private static final String URI_COMPONENTS_BUILDER_FQN = "org.springframework.web.util.UriComponentsBuilder";
    private static final String URI_COMPONENTS_FQN = "org.springframework.web.util.UriComponents";
    private static final String URL_ENCODER_FQN = "java.net.URLEncoder";
    private static final String URI_UTILS_FQN = "org.springframework.web.util.UriUtils";

    private static final JavaType.FullyQualified STRING_TYPE = JavaType.ShallowClass.build("java.lang.String");

    private static final Map<String, Integer> REST_TEMPLATE_VARARGS_START = Map.ofEntries(
            Map.entry("getForObject", 2),
            Map.entry("getForEntity", 2),
            Map.entry("headForHeaders", 1),
            Map.entry("optionsForAllow", 1),
            Map.entry("postForLocation", 2),
            Map.entry("postForObject", 3),
            Map.entry("postForEntity", 3),
            Map.entry("put", 2),
            Map.entry("patchForObject", 3),
            Map.entry("delete", 1),
            Map.entry("exchange", 4),
            Map.entry("execute", 4)
    );

    private static final Pattern FORMAT_SPECIFIER_PATTERN = Pattern.compile(
            "%(?:(\\d+)\\$)?([-#+ 0,(<]*)?(\\d+)?(?:\\.(\\d+))?([a-zA-Z%])"
    );
    private static final Pattern QUERY_PARAM_SUFFIX_PATTERN = Pattern.compile(
            ".*[?&]([A-Za-z0-9_.-]+)=$"
    );
    private static final Pattern URI_PLACEHOLDER_PATTERN = Pattern.compile(
            "\\{([A-Za-z0-9_.-]+)}"
    );

    private static final String REMOVE_VAR_DECL_IDS = "foobar.removeVarDeclIds";

    @Override
    public String getDisplayName() {
        return "Use RestTemplate URI templates instead of dynamic URL strings";
    }

    @Override
    public String getDescription() {
        return "Rewrites safe dynamic URL concatenation, String.format(), .formatted(), and simple "
                + "UriComponentsBuilder calls into parameterized RestTemplate URI templates, and "
                + "flags unsafe patterns (such as pre-built URI, .encode(), or %06d) for manual review.";
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                new UsesType<>(REST_TEMPLATE_FQN, false),
                new UseRestTemplateUriTemplateVisitor()
        );
    }

    private sealed interface AnalysisResult {
        record AlreadyCompliant() implements AnalysisResult {
        }

        record AutoFix(
                Expression basePrefixExpr,
                String templateString,
                List<Expression> varargExprs,
                boolean usedUriComponentsBuilder
        ) implements AnalysisResult {
        }

        record Unsafe(String reason) implements AnalysisResult {
        }
    }

    private static class UseRestTemplateUriTemplateVisitor extends JavaIsoVisitor<ExecutionContext> {

        @Override
        public J.Block visitBlock(J.Block block, ExecutionContext ctx) {
            J.Block b = super.visitBlock(block, ctx);
            Set<UUID> toRemove = getCursor().getMessage(REMOVE_VAR_DECL_IDS);
            if (toRemove == null || toRemove.isEmpty()) {
                return b;
            }
            List<Statement> filtered = new ArrayList<>(b.getStatements().size());
            boolean removed = false;
            for (Statement st : b.getStatements()) {
                if (toRemove.contains(st.getId())) {
                    removed = true;
                } else {
                    filtered.add(st);
                }
            }
            return removed ? b.withStatements(filtered) : b;
        }

        @Override
        public J.MethodInvocation visitMethodInvocation(J.MethodInvocation methodInvocation, ExecutionContext ctx) {
            J.MethodInvocation mi = super.visitMethodInvocation(methodInvocation, ctx);
            if (!isRestTemplateHttpCall(mi)) {
                return mi;
            }

            List<Expression> args = realArgs(mi.getArguments());
            if (args.isEmpty()) {
                return mi;
            }

            Expression arg0 = args.get(0);
            if (isPrebuiltUriOrRequestEntity(arg0)) {
                return ReviewMarkers.markForManualReview(
                        mi,
                        getCursor(),
                        "Pre-built URI/RequestEntity bypasses RestTemplate URI template metrics "
                                + "(recorded as uri=\"none\"); migrate manually to a String URI template"
                );
            }

            if (!isStringExpression(arg0)) {
                return mi;
            }

            Integer varargsStartIndex = REST_TEMPLATE_VARARGS_START.get(mi.getSimpleName());
            if (varargsStartIndex == null || args.size() < varargsStartIndex) {
                return mi;
            }

            if (ReviewMarkers.isAlreadyMarked(mi, getCursor())) {
                return mi;
            }

            LocalVarResolution resolution = resolveUrlExpression(arg0, getCursor());
            if (args.size() > varargsStartIndex) {
                if (resolution.alreadyCompliant()) {
                    return mi;
                }
                return ReviewMarkers.markForManualReview(
                        mi,
                        getCursor(),
                        "RestTemplate call mixes dynamic URL construction with existing URI variables; review manually"
                );
            }

            AnalysisResult analysis = resolution.analysis();
            if (analysis instanceof AnalysisResult.AlreadyCompliant) {
                return mi;
            }
            if (analysis instanceof AnalysisResult.Unsafe unsafe) {
                return ReviewMarkers.markForManualReview(mi, getCursor(), unsafe.reason());
            }

            AnalysisResult.AutoFix fix = (AnalysisResult.AutoFix) analysis;
            for (Expression vararg : fix.varargExprs()) {
                if (vararg instanceof J.Literal lit && lit.getType() == JavaType.Primitive.Null) {
                    return ReviewMarkers.markForManualReview(
                            mi,
                            getCursor(),
                            "Null literal in URL has different semantics in URI templates; review manually"
                    );
                }
            }
            if (fix.varargExprs().size() == 1) {
                JavaType singleType = fix.varargExprs().get(0).getType();
                if (singleType instanceof JavaType.Array || TypeUtils.isAssignableTo("java.util.Map", singleType)) {
                    return ReviewMarkers.markForManualReview(
                            mi,
                            getCursor(),
                            "Single Map or array argument would bind to the wrong RestTemplate overload; review manually"
                    );
                }
            }
            J.MethodInvocation rewritten = applyAutoFix(mi, args, fix);
            if (resolution.removableVarDecl() != null && resolution.declaringBlockCursor() != null) {
                resolution.declaringBlockCursor()
                        .computeMessageIfAbsent(REMOVE_VAR_DECL_IDS, k -> new HashSet<UUID>())
                        .add(resolution.removableVarDecl().getId());
            }
            if (fix.usedUriComponentsBuilder()) {
                maybeRemoveImport(URI_COMPONENTS_BUILDER_FQN);
            }
            return rewritten;
        }

        private record LocalVarResolution(
                AnalysisResult analysis,
                J.VariableDeclarations removableVarDecl,
                Cursor declaringBlockCursor
        ) {
            boolean alreadyCompliant() {
                return analysis instanceof AnalysisResult.AlreadyCompliant;
            }
        }

        private LocalVarResolution resolveUrlExpression(Expression arg0, Cursor miCursor) {
            Expression unwrapped = unwrapParens(arg0);
            if (unwrapped instanceof J.Identifier id) {
                // Check if this refers to a local variable declared in an enclosing block of the current executable
                Cursor scopeCursor = findEnclosingExecutableCursor(miCursor);
                J scopeNode = scopeCursor != null ? (J) scopeCursor.getValue() : null;
                if (scopeNode != null) {
                    LocalDeclMatch declMatch = findLocalDeclaration(miCursor, id.getSimpleName());
                    if (declMatch != null) {
                        Expression init = declMatch.namedVar().getInitializer();
                        if (init == null) {
                            return new LocalVarResolution(
                                    new AnalysisResult.Unsafe("Uninitialized local URL variable cannot be safely migrated; review manually"),
                                    null, null
                            );
                        }
                        AnalysisResult initAnalysis = analyzeExpression(init);
                        if (initAnalysis instanceof AnalysisResult.AlreadyCompliant) {
                            return new LocalVarResolution(initAnalysis, null, null);
                        }
                        int usages = countIdentifierUsages(scopeNode, id.getSimpleName());
                        boolean mutated = isVariableMutated(scopeNode, id.getSimpleName());
                        if (usages == 1 && !mutated) {
                            return new LocalVarResolution(initAnalysis, declMatch.varDecl(), declMatch.blockCursor());
                        }
                        if (initAnalysis instanceof AnalysisResult.Unsafe) {
                            return new LocalVarResolution(initAnalysis, null, null);
                        }
                        return new LocalVarResolution(
                                new AnalysisResult.Unsafe("Local URL variable is reassigned or used multiple times; review manually"),
                                null, null
                        );
                    }
                }
                // Non-local identifier (e.g. field `baseUrl` or method parameter `url`) -> treat as already compliant
                return new LocalVarResolution(new AnalysisResult.AlreadyCompliant(), null, null);
            }

            if (unwrapped instanceof J.FieldAccess) {
                return new LocalVarResolution(new AnalysisResult.AlreadyCompliant(), null, null);
            }

            return new LocalVarResolution(analyzeExpression(arg0), null, null);
        }

        private AnalysisResult analyzeExpression(Expression rawExpr) {
            Expression expr = unwrapParens(rawExpr);

            if (expr instanceof J.Literal lit && lit.getValue() instanceof String) {
                return new AnalysisResult.AlreadyCompliant();
            }

            if (expr instanceof J.Identifier || expr instanceof J.FieldAccess) {
                return new AnalysisResult.AlreadyCompliant();
            }

            if (expr instanceof J.Binary bin && bin.getOperator() == J.Binary.Type.Addition) {
                return analyzeConcatenation(bin);
            }

            if (containsUnsafeConstructs(expr)) {
                return new AnalysisResult.Unsafe(
                        "URLEncoder.encode / UriUtils.encode in URL risks double-encoding with URI templates; migrate manually"
                );
            }

            if (expr instanceof J.MethodInvocation mi) {
                if (isStringFormatCall(mi)) {
                    return analyzeFormatCall(null, mi.getArguments().get(0),
                            mi.getArguments().subList(1, mi.getArguments().size()));
                }
                if (isStringFormattedCall(mi)) {
                    return analyzeFormatCall(null, mi.getSelect(), realArgs(mi.getArguments()));
                }
                if (isUriComponentsBuilderToUriString(mi)) {
                    return analyzeUriComponentsBuilder(mi);
                }
            }

            return new AnalysisResult.Unsafe(
                    "Dynamic/opaque URL expression cannot be safely converted to a URI template; review manually"
            );
        }

        private AnalysisResult analyzeConcatenation(J.Binary root) {
            List<Expression> terms = new ArrayList<>();
            flattenAddition(root, terms);

            // Handle `baseUrl + String.format(...)` or `baseUrl + "...".formatted(...)`
            if (terms.size() == 2) {
                Expression t0 = unwrapParens(terms.get(0));
                Expression t1 = unwrapParens(terms.get(1));
                if (!(t0 instanceof J.Literal) && t1 instanceof J.MethodInvocation mi) {
                    if (isStringFormatCall(mi)) {
                        return analyzeFormatCall(t0, mi.getArguments().get(0),
                                mi.getArguments().subList(1, mi.getArguments().size()));
                    }
                    if (isStringFormattedCall(mi)) {
                        return analyzeFormatCall(t0, mi.getSelect(), realArgs(mi.getArguments()));
                    }
                }
            }

            Expression basePrefixExpr = null;
            int startIndex = 0;

            if (terms.size() >= 2 && !(unwrapParens(terms.get(0)) instanceof J.Literal)) {
                Expression t1 = unwrapParens(terms.get(1));
                if (t1 instanceof J.Literal lit && lit.getValue() instanceof String s
                        && (s.startsWith("/") || s.startsWith("?"))) {
                    basePrefixExpr = unwrapParens(terms.get(0));
                    startIndex = 1;
                }
            }

            boolean allRemainingLiterals = true;
            for (int i = startIndex; i < terms.size(); i++) {
                Expression term = unwrapParens(terms.get(i));
                if (!(term instanceof J.Literal lit && lit.getValue() instanceof String)) {
                    allRemainingLiterals = false;
                    break;
                }
            }
            if (allRemainingLiterals) {
                return new AnalysisResult.AlreadyCompliant();
            }

            boolean hasDynamicPart = false;
            StringBuilder template = new StringBuilder();
            List<Expression> varargs = new ArrayList<>();
            Set<String> usedNames = new HashSet<>();

            for (int i = startIndex; i < terms.size(); i++) {
                Expression term = unwrapParens(terms.get(i));
                if (term instanceof J.Literal lit && lit.getValue() instanceof String s) {
                    if (s.indexOf('{') >= 0 || s.indexOf('}') >= 0) {
                        return new AnalysisResult.Unsafe(
                                "URL concatenation already contains '{' or '}'; review manually"
                        );
                    }
                    if (s.indexOf('#') >= 0) {
                        return new AnalysisResult.Unsafe(
                                "URL contains fragment ('#'); review manually"
                        );
                    }
                    template.append(s);
                } else {
                    hasDynamicPart = true;
                    String unsafeReason = unsafeConstructReason(term);
                    if (unsafeReason != null) {
                        return new AnalysisResult.Unsafe(unsafeReason);
                    }
                    String preceding = template.toString();
                    if (!preceding.endsWith("/") && !preceding.endsWith("=")) {
                        return new AnalysisResult.Unsafe(
                                "Dynamic URL segment is not a standalone path/query value; review manually"
                        );
                    }
                    String placeholder = derivePlaceholderName(term, preceding, usedNames);
                    template.append('{').append(placeholder).append('}');
                    varargs.add(term);
                }
            }

            if (!hasDynamicPart) {
                return new AnalysisResult.AlreadyCompliant();
            }

            return new AnalysisResult.AutoFix(basePrefixExpr, template.toString(), varargs, false);
        }

        private AnalysisResult analyzeFormatCall(
                Expression outerBasePrefix,
                Expression formatExpr,
                List<Expression> formatArgs) {
            Expression unwrappedFormat = unwrapParens(formatExpr);
            if (!(unwrappedFormat instanceof J.Literal lit) || !(lit.getValue() instanceof String fmt)) {
                return new AnalysisResult.Unsafe(
                        "String.format(Locale, ...) or non-literal format pattern cannot be safely migrated; review manually"
                );
            }

            if (fmt.indexOf('{') >= 0 || fmt.indexOf('}') >= 0) {
                return new AnalysisResult.Unsafe(
                        "Format pattern already contains '{' or '}'; review manually"
                );
            }

            if (fmt.indexOf('#') >= 0) {
                return new AnalysisResult.Unsafe(
                        "URL contains fragment ('#'); review manually"
                );
            }

            record Specifier(int start, int end, String raw) {
            }

            List<Specifier> specifiers = new ArrayList<>();
            Matcher matcher = FORMAT_SPECIFIER_PATTERN.matcher(fmt);
            while (matcher.find()) {
                String argIndex = matcher.group(1);
                String flags = matcher.group(2);
                String width = matcher.group(3);
                String precision = matcher.group(4);
                String conv = matcher.group(5);
                boolean simple = argIndex == null
                        && (flags == null || flags.isEmpty())
                        && width == null
                        && precision == null
                        && ("s".equals(conv) || "d".equals(conv));
                if (!simple) {
                    return new AnalysisResult.Unsafe(
                            "Unsupported format specifier (" + matcher.group() + ") in URL; migrate manually"
                    );
                }
                specifiers.add(new Specifier(matcher.start(), matcher.end(), matcher.group()));
            }

            if (specifiers.isEmpty()) {
                return new AnalysisResult.AlreadyCompliant();
            }

            if (specifiers.size() != formatArgs.size()) {
                return new AnalysisResult.Unsafe(
                        "Format specifier count does not match argument count; review manually"
                );
            }

            for (Expression arg : formatArgs) {
                if (containsUnsafeConstructs(arg)) {
                    return new AnalysisResult.Unsafe(
                            "URLEncoder.encode / UriUtils.encode in URL risks double-encoding with URI templates; migrate manually"
                    );
                }
            }

            Expression basePrefixExpr = outerBasePrefix;
            int specStartIdx = 0;
            int textStartOffset = 0;

            if (basePrefixExpr == null && specifiers.get(0).start() == 0) {
                int firstEnd = specifiers.get(0).end();
                String restAfterFirst = fmt.substring(firstEnd);
                if (restAfterFirst.startsWith("/") || restAfterFirst.startsWith("?")) {
                    basePrefixExpr = unwrapParens(formatArgs.get(0));
                    specStartIdx = 1;
                    textStartOffset = firstEnd;
                }
            }

            if (specStartIdx >= specifiers.size()) {
                return new AnalysisResult.AlreadyCompliant();
            }

            StringBuilder template = new StringBuilder();
            List<Expression> varargs = new ArrayList<>();
            Set<String> usedNames = new HashSet<>();
            int cursorPos = textStartOffset;

            for (int i = specStartIdx; i < specifiers.size(); i++) {
                Specifier sp = specifiers.get(i);
                template.append(fmt, cursorPos, sp.start());
                String preceding = template.toString();
                if (!preceding.endsWith("/") && !preceding.endsWith("=")) {
                    return new AnalysisResult.Unsafe(
                            "Dynamic format argument is not a standalone path/query value; review manually"
                    );
                }
                Expression argExpr = unwrapParens(formatArgs.get(i));
                String placeholder = derivePlaceholderName(argExpr, preceding, usedNames);
                template.append('{').append(placeholder).append('}');
                varargs.add(argExpr);
                cursorPos = sp.end();
            }
            template.append(fmt.substring(cursorPos));

            return new AnalysisResult.AutoFix(basePrefixExpr, template.toString(), varargs, false);
        }

        private AnalysisResult analyzeUriComponentsBuilder(J.MethodInvocation toUriStringCall) {
            Expression current = toUriStringCall.getSelect();
            List<Expression> expandArgs = null;

            if (current instanceof J.MethodInvocation mi) {
                String name = mi.getSimpleName();
                if ("build".equals(name)) {
                    List<Expression> buildArgs = realArgs(mi.getArguments());
                    if (!buildArgs.isEmpty()) {
                        return new AnalysisResult.Unsafe(
                                "UriComponentsBuilder uses build(encoded) or unsupported arguments; migrate manually"
                        );
                    }
                    expandArgs = List.of();
                    current = mi.getSelect();
                } else if ("buildAndExpand".equals(name)) {
                    List<Expression> args = realArgs(mi.getArguments());
                    if (args.size() == 1 && TypeUtils.isAssignableTo("java.util.Map", args.get(0).getType())) {
                        return new AnalysisResult.Unsafe(
                                "UriComponentsBuilder.buildAndExpand(Map) is not auto-migrated; review manually"
                        );
                    }
                    for (Expression a : args) {
                        if (containsUnsafeConstructs(a)) {
                            return new AnalysisResult.Unsafe(
                                    "URLEncoder.encode / UriUtils.encode in UriComponentsBuilder; migrate manually"
                            );
                        }
                    }
                    expandArgs = args;
                    current = mi.getSelect();
                }
            }

            record QueryStep(String key, Expression valueExpr) {
            }

            List<String> reversedPaths = new ArrayList<>();
            List<QueryStep> reversedQueries = new ArrayList<>();
            Expression rootBaseExpr = null;

            while (current instanceof J.MethodInvocation step) {
                String name = step.getSimpleName();
                List<Expression> stepArgs = realArgs(step.getArguments());
                if (("fromUriString".equals(name) || "fromHttpUrl".equals(name))
                        && stepArgs.size() == 1
                        && isUriComponentsBuilderSelect(step.getSelect())) {
                    rootBaseExpr = unwrapParens(stepArgs.get(0));
                    break;
                }
                if ("path".equals(name) && stepArgs.size() == 1) {
                    Expression pathArg = unwrapParens(stepArgs.get(0));
                    if (!(pathArg instanceof J.Literal lit) || !(lit.getValue() instanceof String pathStr)) {
                        return new AnalysisResult.Unsafe(
                                "UriComponentsBuilder uses non-literal .path(...); migrate manually"
                        );
                    }
                    reversedPaths.add(pathStr);
                    current = step.getSelect();
                    continue;
                }
                if ("queryParam".equals(name) && stepArgs.size() == 2) {
                    Expression keyArg = unwrapParens(stepArgs.get(0));
                    Expression valArg = unwrapParens(stepArgs.get(1));
                    if (!(keyArg instanceof J.Literal lit) || !(lit.getValue() instanceof String keyStr)) {
                        return new AnalysisResult.Unsafe(
                                "UriComponentsBuilder uses non-literal query parameter key; migrate manually"
                        );
                    }
                    if (isCollectionOrArray(valArg) || containsUnsafeConstructs(valArg)) {
                        return new AnalysisResult.Unsafe(
                                "UriComponentsBuilder queryParam uses Collection/array/encoder; migrate manually"
                        );
                    }
                    reversedQueries.add(new QueryStep(keyStr, valArg));
                    current = step.getSelect();
                    continue;
                }
                return new AnalysisResult.Unsafe(
                        "UriComponentsBuilder uses encode()/conditional/unsupported operations; migrate manually"
                );
            }

            if (rootBaseExpr == null || containsUnsafeConstructs(rootBaseExpr)) {
                return new AnalysisResult.Unsafe(
                        "UriComponentsBuilder root must be fromUriString(...) or fromHttpUrl(...); migrate manually"
                );
            }

            Collections.reverse(reversedPaths);
            Collections.reverse(reversedQueries);

            StringBuilder combinedPath = new StringBuilder();
            for (String p : reversedPaths) {
                combinedPath.append(p);
            }
            String pathStr = combinedPath.toString();
            if (pathStr.indexOf('?') >= 0 && !reversedQueries.isEmpty()) {
                return new AnalysisResult.Unsafe(
                        "UriComponentsBuilder mixes inline '?' query string with .queryParam(); migrate manually"
                );
            }

            Set<String> usedNames = new HashSet<>();
            int pathPlaceholderCount = 0;
            Matcher phMatcher = URI_PLACEHOLDER_PATTERN.matcher(pathStr);
            while (phMatcher.find()) {
                pathPlaceholderCount++;
                usedNames.add(phMatcher.group(1));
            }

            List<Expression> effectiveExpand = expandArgs != null ? expandArgs : List.of();
            if (pathPlaceholderCount != effectiveExpand.size()) {
                return new AnalysisResult.Unsafe(
                        "UriComponentsBuilder placeholder count does not match buildAndExpand arguments; migrate manually"
                );
            }

            if (pathPlaceholderCount == 0 && reversedQueries.isEmpty()) {
                return new AnalysisResult.AlreadyCompliant();
            }

            StringBuilder fullTemplate = new StringBuilder(pathStr);
            List<Expression> varargs = new ArrayList<>(effectiveExpand);

            for (int i = 0; i < reversedQueries.size(); i++) {
                QueryStep qs = reversedQueries.get(i);
                fullTemplate.append(i == 0 ? '?' : '&');
                String placeholder = makeUniqueName(sanitizePlaceholder(qs.key()), usedNames);
                fullTemplate.append(qs.key()).append("={").append(placeholder).append('}');
                varargs.add(qs.valueExpr());
            }

            if (rootBaseExpr instanceof J.Literal baseLit && baseLit.getValue() instanceof String baseStr) {
                return new AnalysisResult.AutoFix(null, baseStr + fullTemplate, varargs, true);
            }

            return new AnalysisResult.AutoFix(rootBaseExpr, fullTemplate.toString(), varargs, true);
        }

        private J.MethodInvocation applyAutoFix(
                J.MethodInvocation mi,
                List<Expression> origArgs,
                AnalysisResult.AutoFix fix) {
            Expression origArg0 = origArgs.get(0);
            String escaped = escapeJavaString(fix.templateString());
            J.Literal templateLit = new J.Literal(
                    UUID.randomUUID(),
                    fix.basePrefixExpr() == null ? origArg0.getPrefix() : Space.SINGLE_SPACE,
                    Markers.EMPTY,
                    fix.templateString(),
                    "\"" + escaped + "\"",
                    null,
                    JavaType.Primitive.String
            );

            Expression newArg0;
            if (fix.basePrefixExpr() == null) {
                newArg0 = templateLit;
            } else {
                Expression baseExpr = fix.basePrefixExpr().withPrefix(origArg0.getPrefix());
                newArg0 = new J.Binary(
                        UUID.randomUUID(),
                        Space.EMPTY,
                        Markers.EMPTY,
                        baseExpr,
                        new JLeftPadded<>(Space.SINGLE_SPACE, J.Binary.Type.Addition, Markers.EMPTY),
                        templateLit,
                        STRING_TYPE
                );
            }

            JContainer<Expression> argsContainer = mi.getPadding().getArguments();
            List<JRightPadded<Expression>> origPadded = argsContainer.getPadding().getElements();
            Space trailingAfter = origPadded.get(origPadded.size() - 1).getAfter();

            List<JRightPadded<Expression>> newPadded = new ArrayList<>(origPadded.size() + fix.varargExprs().size());
            Space arg0After = origPadded.size() > 1 ? origPadded.get(0).getAfter() : Space.EMPTY;
            newPadded.add(origPadded.get(0).withElement(newArg0).withAfter(arg0After));

            for (int i = 1; i < origPadded.size(); i++) {
                JRightPadded<Expression> elem = origPadded.get(i);
                if (i == origPadded.size() - 1) {
                    elem = elem.withAfter(Space.EMPTY);
                }
                newPadded.add(elem);
            }

            List<Expression> varargs = fix.varargExprs();
            for (int i = 0; i < varargs.size(); i++) {
                JRightPadded<Expression> padded = JRightPadded.build(varargs.get(i).withPrefix(Space.SINGLE_SPACE));
                if (i == varargs.size() - 1) {
                    padded = padded.withAfter(trailingAfter);
                }
                newPadded.add(padded);
            }

            return mi.getPadding().withArguments(
                    JContainer.build(argsContainer.getBefore(), newPadded, argsContainer.getMarkers())
            );
        }

        private static boolean isRestTemplateHttpCall(J.MethodInvocation mi) {
            if (!REST_TEMPLATE_VARARGS_START.containsKey(mi.getSimpleName())) {
                return false;
            }
            if (mi.getSelect() != null && TypeUtils.isOfClassType(mi.getSelect().getType(), REST_TEMPLATE_FQN)) {
                return true;
            }
            return mi.getMethodType() != null
                    && TypeUtils.isOfClassType(mi.getMethodType().getDeclaringType(), REST_TEMPLATE_FQN);
        }

        private static boolean isPrebuiltUriOrRequestEntity(Expression arg0) {
            JavaType type = arg0.getType();
            return TypeUtils.isOfClassType(type, URI_FQN) || TypeUtils.isAssignableTo(REQUEST_ENTITY_FQN, type);
        }

        private static boolean isStringExpression(Expression arg0) {
            return TypeUtils.isString(arg0.getType());
        }

        private static boolean isStringFormatCall(J.MethodInvocation mi) {
            if (!"format".equals(mi.getSimpleName()) || mi.getSelect() == null) {
                return false;
            }
            if (!TypeUtils.isString(mi.getSelect().getType())
                    && !(mi.getSelect() instanceof J.Identifier id && "String".equals(id.getSimpleName()))) {
                return false;
            }
            List<Expression> args = realArgs(mi.getArguments());
            return !args.isEmpty();
        }

        private static boolean isStringFormattedCall(J.MethodInvocation mi) {
            return "formatted".equals(mi.getSimpleName())
                    && mi.getSelect() != null
                    && unwrapParens(mi.getSelect()) instanceof J.Literal lit
                    && lit.getValue() instanceof String;
        }

        private static boolean isUriComponentsBuilderToUriString(J.MethodInvocation mi) {
            if (!"toUriString".equals(mi.getSimpleName()) || !realArgs(mi.getArguments()).isEmpty()) {
                return false;
            }
            if (mi.getSelect() == null) {
                return false;
            }
            JavaType selectType = mi.getSelect().getType();
            return TypeUtils.isAssignableTo(URI_COMPONENTS_BUILDER_FQN, selectType)
                    || TypeUtils.isAssignableTo(URI_COMPONENTS_FQN, selectType);
        }

        private static boolean isUriComponentsBuilderSelect(Expression select) {
            if (select == null) {
                return false;
            }
            if (TypeUtils.isOfClassType(select.getType(), URI_COMPONENTS_BUILDER_FQN)) {
                return true;
            }
            return select instanceof J.Identifier id && "UriComponentsBuilder".equals(id.getSimpleName());
        }

        private static boolean isCollectionOrArray(Expression expr) {
            JavaType type = expr.getType();
            if (type instanceof JavaType.Array) {
                return true;
            }
            return TypeUtils.isAssignableTo("java.util.Collection", type);
        }

        private static boolean containsUnsafeConstructs(Expression expr) {
            return unsafeConstructReason(expr) != null;
        }

        private static String unsafeConstructReason(Expression expr) {
            String[] reason = {null};
            new JavaIsoVisitor<Integer>() {
                @Override
                public J.Ternary visitTernary(J.Ternary ternary, Integer p) {
                    if (reason[0] == null) {
                        reason[0] = "Conditional (ternary) expression in URL cannot be safely converted to a static URI template; review manually";
                    }
                    return ternary;
                }

                @Override
                public J.MethodInvocation visitMethodInvocation(J.MethodInvocation mi, Integer p) {
                    if (reason[0] != null) {
                        return mi;
                    }
                    String name = mi.getSimpleName();
                    if (mi.getSelect() != null) {
                        JavaType selType = mi.getSelect().getType();
                        boolean isEncoderType = TypeUtils.isOfClassType(selType, URL_ENCODER_FQN)
                                || TypeUtils.isOfClassType(selType, URI_UTILS_FQN)
                                || (mi.getSelect() instanceof J.Identifier id
                                && ("URLEncoder".equals(id.getSimpleName()) || "UriUtils".equals(id.getSimpleName())));
                        if (isEncoderType && name.startsWith("encode")) {
                            reason[0] = "URLEncoder.encode / UriUtils.encode in URL risks double-encoding with URI templates; migrate manually";
                            return mi;
                        }
                    }
                    return super.visitMethodInvocation(mi, p);
                }
            }.visit(expr, 0);
            return reason[0];
        }

        private static void flattenAddition(Expression expr, List<Expression> out) {
            Expression unwrapped = unwrapParens(expr);
            if (unwrapped instanceof J.Binary bin && bin.getOperator() == J.Binary.Type.Addition) {
                flattenAddition(bin.getLeft(), out);
                flattenAddition(bin.getRight(), out);
            } else {
                out.add(unwrapped);
            }
        }

        private static Expression unwrapParens(Expression expr) {
            Expression cur = expr;
            while (cur instanceof J.Parentheses<?> parens && parens.getTree() instanceof Expression inner) {
                cur = inner;
            }
            return cur;
        }

        private static List<Expression> realArgs(List<Expression> args) {
            if (args.size() == 1 && args.get(0) instanceof J.Empty) {
                return List.of();
            }
            return args;
        }

        private static String derivePlaceholderName(
                Expression expr,
                String precedingLiteral,
                Set<String> usedNames) {
            Matcher queryMatcher = QUERY_PARAM_SUFFIX_PATTERN.matcher(precedingLiteral);
            String candidate = null;
            if (queryMatcher.matches()) {
                candidate = queryMatcher.group(1);
            } else if (expr instanceof J.Identifier id) {
                candidate = id.getSimpleName();
            } else if (expr instanceof J.FieldAccess fa) {
                candidate = fa.getSimpleName();
            } else if (expr instanceof J.MethodInvocation getter) {
                String methodName = getter.getSimpleName();
                if (methodName.startsWith("get") && methodName.length() > 3 && Character.isUpperCase(methodName.charAt(3))) {
                    candidate = Character.toLowerCase(methodName.charAt(3)) + methodName.substring(4);
                } else {
                    candidate = methodName;
                }
            }
            String sanitized = sanitizePlaceholder(candidate);
            return makeUniqueName(sanitized, usedNames);
        }

        private static String sanitizePlaceholder(String raw) {
            if (raw == null || raw.isBlank()) {
                return "param";
            }
            String cleaned = raw.replaceAll("[^A-Za-z0-9_.-]", "");
            return cleaned.isEmpty() ? "param" : cleaned;
        }

        private static String makeUniqueName(String base, Set<String> usedNames) {
            if (usedNames.add(base)) {
                return base;
            }
            int i = 2;
            while (!usedNames.add(base + i)) {
                i++;
            }
            return base + i;
        }

        private static String escapeJavaString(String s) {
            StringBuilder sb = new StringBuilder(s.length());
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '\\' -> sb.append("\\\\");
                    case '"' -> sb.append("\\\"");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> sb.append(c);
                }
            }
            return sb.toString();
        }

        private static Cursor findEnclosingExecutableCursor(Cursor cursor) {
            Cursor c = cursor;
            while (c != null) {
                Object val = c.getValue();
                if (val instanceof J.MethodDeclaration) {
                    return c;
                }
                if (val instanceof J.Block && c.getParentTreeCursor().getValue() instanceof J.ClassDeclaration) {
                    return c;
                }
                c = c.getParentTreeCursor();
            }
            return null;
        }

        private record LocalDeclMatch(
                J.VariableDeclarations varDecl,
                J.VariableDeclarations.NamedVariable namedVar,
                Cursor blockCursor
        ) {
        }

        private static LocalDeclMatch findLocalDeclaration(Cursor miCursor, String varName) {
            // Walk up blocks up to enclosing executable, finding the closest preceding J.VariableDeclarations
            List<Cursor> blockChain = new ArrayList<>();
            Cursor c = miCursor;
            Object childNode = miCursor.getValue();
            while (c != null) {
                Object val = c.getValue();
                if (val instanceof J.Block block) {
                    int stopIdx = findStatementIndexContaining(block.getStatements(), childNode);
                    for (int i = (stopIdx >= 0 ? stopIdx - 1 : block.getStatements().size() - 1); i >= 0; i--) {
                        Statement st = block.getStatements().get(i);
                        if (st instanceof J.VariableDeclarations vd && vd.getVariables().size() == 1) {
                            J.VariableDeclarations.NamedVariable nv = vd.getVariables().get(0);
                            if (varName.equals(nv.getSimpleName()) && TypeUtils.isString(vd.getType())) {
                                return new LocalDeclMatch(vd, nv, c);
                            }
                        }
                    }
                    if (c.getParentTreeCursor().getValue() instanceof J.ClassDeclaration) {
                        break;
                    }
                }
                if (val instanceof J.MethodDeclaration md) {
                    // If it's a method parameter, it's NOT a local VariableDeclarations statement inside a block
                    for (Statement param : md.getParameters()) {
                        if (param instanceof J.VariableDeclarations vd) {
                            for (J.VariableDeclarations.NamedVariable nv : vd.getVariables()) {
                                if (varName.equals(nv.getSimpleName())) {
                                    return null;
                                }
                            }
                        }
                    }
                    break;
                }
                childNode = val;
                c = c.getParentTreeCursor();
            }
            return null;
        }

        private static int findStatementIndexContaining(List<Statement> stmts, Object descendant) {
            if (!(descendant instanceof J target)) {
                return -1;
            }
            UUID targetId = target.getId();
            for (int i = 0; i < stmts.size(); i++) {
                Statement st = stmts.get(i);
                if (st.getId().equals(targetId) || containsId(st, targetId)) {
                    return i;
                }
            }
            return -1;
        }

        private static boolean containsId(J root, UUID targetId) {
            boolean[] found = {false};
            new JavaIsoVisitor<Integer>() {
                @Override
                public J visit(org.openrewrite.Tree tree, Integer p) {
                    if (found[0] || tree == null) {
                        return (J) tree;
                    }
                    if (targetId.equals(tree.getId())) {
                        found[0] = true;
                        return (J) tree;
                    }
                    return super.visit(tree, p);
                }
            }.visit(root, 0);
            return found[0];
        }

        private static int countIdentifierUsages(J scope, String varName) {
            int[] count = {0};
            new JavaIsoVisitor<Integer>() {
                @Override
                public J.VariableDeclarations.NamedVariable visitVariable(J.VariableDeclarations.NamedVariable variable, Integer p) {
                    // Do not count the declaration name itself; only count usages in initializer if any
                    if (variable.getInitializer() != null) {
                        visit(variable.getInitializer(), p);
                    }
                    return variable;
                }

                @Override
                public J.FieldAccess visitFieldAccess(J.FieldAccess fieldAccess, Integer p) {
                    // Only visit target (not fieldAccess.getName(), which is a property name, not local var)
                    visit(fieldAccess.getTarget(), p);
                    return fieldAccess;
                }

                @Override
                public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, Integer p) {
                    // Do not count method name identifier; visit select and arguments
                    if (method.getSelect() != null) {
                        visit(method.getSelect(), p);
                    }
                    for (Expression arg : method.getArguments()) {
                        visit(arg, p);
                    }
                    return method;
                }

                @Override
                public J.Identifier visitIdentifier(J.Identifier identifier, Integer p) {
                    if (varName.equals(identifier.getSimpleName())) {
                        count[0]++;
                    }
                    return identifier;
                }
            }.visit(scope, 0);
            return count[0];
        }

        private static boolean isVariableMutated(J scope, String varName) {
            boolean[] mutated = {false};
            new JavaIsoVisitor<Integer>() {
                @Override
                public J.Assignment visitAssignment(J.Assignment assignment, Integer p) {
                    if (assignment.getVariable() instanceof J.Identifier id && varName.equals(id.getSimpleName())) {
                        mutated[0] = true;
                    }
                    return super.visitAssignment(assignment, p);
                }

                @Override
                public J.AssignmentOperation visitAssignmentOperation(J.AssignmentOperation assignOp, Integer p) {
                    if (assignOp.getVariable() instanceof J.Identifier id && varName.equals(id.getSimpleName())) {
                        mutated[0] = true;
                    }
                    return super.visitAssignmentOperation(assignOp, p);
                }
            }.visit(scope, 0);
            return mutated[0];
        }
    }
}
