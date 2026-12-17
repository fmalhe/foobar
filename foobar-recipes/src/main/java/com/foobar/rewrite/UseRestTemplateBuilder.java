package com.foobar.rewrite;

import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Replaces safe direct {@code new RestTemplate()} instantiations in Spring beans and {@code @Bean}
 * methods with constructor/method-injected {@code RestTemplateBuilder}, while flagging unsafe
 * patterns (custom constructor arguments, non-Spring classes, multi-constructor classes, static
 * fields, or post-construction mutations) for manual review.
 */
public class UseRestTemplateBuilder extends Recipe {

    static final String REST_TEMPLATE_FQN = "org.springframework.web.client.RestTemplate";
    static final String REST_TEMPLATE_BUILDER_FQN = "org.springframework.boot.web.client.RestTemplateBuilder";
    private static final String BEAN_ANNOTATION_FQN = "org.springframework.context.annotation.Bean";

    private static final Set<String> SPRING_BEAN_ANNOTATIONS = Set.of(
            "org.springframework.stereotype.Component",
            "org.springframework.stereotype.Service",
            "org.springframework.stereotype.Repository",
            "org.springframework.stereotype.Controller",
            "org.springframework.web.bind.annotation.RestController",
            "org.springframework.context.annotation.Configuration",
            "org.springframework.boot.autoconfigure.SpringBootApplication"
    );

    private static final Set<String> MUTATION_METHODS = Set.of(
            "setRequestFactory",
            "setErrorHandler",
            "setMessageConverters",
            "setUriTemplateHandler",
            "setInterceptors",
            "setClientHttpRequestInitializers",
            "getInterceptors",
            "getMessageConverters",
            "getClientHttpRequestInitializers"
    );

    private static final String REST_TEMPLATE_STUB = """
            package org.springframework.web.client;
            public class RestTemplate {
                public RestTemplate() {}
            }
            """;

    private static final String REST_TEMPLATE_BUILDER_STUB = """
            package org.springframework.boot.web.client;
            import org.springframework.web.client.RestTemplate;
            public class RestTemplateBuilder {
                public RestTemplate build() { return new RestTemplate(); }
            }
            """;

    private static final String PROTOTYPE_HOLDER = """
            package com.foobar.synthetic;
            import org.springframework.boot.web.client.RestTemplateBuilder;
            import org.springframework.web.client.RestTemplate;
            public class TemplateHolder {
                private RestTemplate restTemplate;
                public TemplateHolder(RestTemplateBuilder restTemplateBuilder) {
                    this.restTemplate = restTemplateBuilder.build();
                }
            }
            """;

    @Override
    public String getDisplayName() {
        return "Inject RestTemplateBuilder instead of new RestTemplate()";
    }

    @Override
    public String getDescription() {
        return "Replaces safe zero-arg new RestTemplate() calls with RestTemplateBuilder.build() "
                + "and flags custom or unsafe RestTemplate instantiations for manual review.";
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                new UsesType<>(REST_TEMPLATE_FQN, false),
                new UseRestTemplateBuilderVisitor()
        );
    }

    private static final class Prototypes {
        private static final J.MethodDeclaration CONSTRUCTOR;
        private static final J.VariableDeclarations BUILDER_PARAM;
        private static final J.Assignment FIELD_ASSIGNMENT;
        private static final J.MethodInvocation BUILD_CALL;
        private static final JavaType.FullyQualified BUILDER_TYPE;

        static {
            J.CompilationUnit cu = JavaParser.fromJavaVersion()
                    .dependsOn(REST_TEMPLATE_STUB, REST_TEMPLATE_BUILDER_STUB)
                    .build()
                    .parse(PROTOTYPE_HOLDER)
                    .map(J.CompilationUnit.class::cast)
                    .findFirst()
                    .orElseThrow();

            J.ClassDeclaration cls = cu.getClasses().get(0);
            J.MethodDeclaration ctor = (J.MethodDeclaration) cls.getBody().getStatements().get(1);
            CONSTRUCTOR = ctor;
            BUILDER_PARAM = (J.VariableDeclarations) ctor.getParameters().get(0);
            FIELD_ASSIGNMENT = (J.Assignment) ctor.getBody().getStatements().get(0);
            BUILD_CALL = (J.MethodInvocation) FIELD_ASSIGNMENT.getAssignment();
            BUILDER_TYPE = TypeUtils.asFullyQualified(BUILDER_PARAM.getType());
        }
    }

    private static class UseRestTemplateBuilderVisitor extends JavaIsoVisitor<ExecutionContext> {

        @Override
        public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
            J.ClassDeclaration cd = classDecl;
            if (cd.getKind() == J.ClassDeclaration.Kind.Type.Class && cd.getBody() != null) {
                cd = transformClassIfApplicable(cd);
            }
            return super.visitClassDeclaration(cd, ctx);
        }

        private J.ClassDeclaration transformClassIfApplicable(J.ClassDeclaration cd) {
            boolean springBean = isSpringBean(cd);
            List<Statement> statements = cd.getBody().getStatements();

            List<J.MethodDeclaration> constructors = new ArrayList<>();
            for (Statement st : statements) {
                if (st instanceof J.MethodDeclaration md && md.isConstructor()) {
                    constructors.add(md);
                }
            }

            Map<String, J.VariableDeclarations.NamedVariable> restTemplateFields = new HashMap<>();
            for (Statement st : statements) {
                if (st instanceof J.VariableDeclarations vd
                        && !vd.hasModifier(J.Modifier.Type.Static)
                        && isRestTemplateType(vd)) {
                    for (J.VariableDeclarations.NamedVariable nv : vd.getVariables()) {
                        restTemplateFields.put(nv.getSimpleName(), nv);
                    }
                }
            }

            boolean changed = false;
            List<Statement> updatedStatements = new ArrayList<>(statements);

            if (springBean && constructors.size() <= 1) {
                J.MethodDeclaration singleCtor = constructors.isEmpty() ? null : constructors.get(0);
                Set<String> mutatedFields = singleCtor != null ? findMutatedFields(singleCtor) : Set.of();

                // Case 1A: Non-static RestTemplate field initialized directly with 0-arg new RestTemplate()
                List<J.VariableDeclarations.NamedVariable> migratedFields = new ArrayList<>();
                for (int i = 0; i < updatedStatements.size(); i++) {
                    Statement st = updatedStatements.get(i);
                    if (st instanceof J.VariableDeclarations vd
                            && !vd.hasModifier(J.Modifier.Type.Static)
                            && isRestTemplateType(vd)
                            && vd.getVariables().size() == 1) {
                        J.VariableDeclarations.NamedVariable nv = vd.getVariables().get(0);
                        if (!mutatedFields.contains(nv.getSimpleName())
                                && nv.getInitializer() instanceof J.NewClass nc
                                && isZeroArgRestTemplate(nc)
                                && !ReviewMarkers.isAlreadyMarked(nc, null)
                                && !ReviewMarkers.hasReviewComment(
                                        nv.getPadding().getInitializer() != null
                                                ? nv.getPadding().getInitializer().getBefore()
                                                : null)) {
                            J.VariableDeclarations.NamedVariable stripped = nv.getPadding().withInitializer(null);
                            updatedStatements.set(i, vd.withVariables(List.of(stripped)));
                            migratedFields.add(stripped);
                            changed = true;
                        }
                    }
                }

                if (!migratedFields.isEmpty()) {
                    String classIndent = cd.getBody().getStatements().stream()
                            .filter(s -> s instanceof J.VariableDeclarations)
                            .findFirst()
                            .map(s -> s.getPrefix().getIndent())
                            .orElse("    ");

                    if (singleCtor == null) {
                        J.MethodDeclaration newCtor = createConstructor(cd, migratedFields, classIndent);
                        int insertIdx = findConstructorInsertIndex(updatedStatements);
                        updatedStatements.add(insertIdx, newCtor);
                        maybeAddImport(REST_TEMPLATE_BUILDER_FQN);
                    } else {
                        String builderParamName = findBuilderParamName(singleCtor);
                        J.MethodDeclaration updatedCtor = singleCtor;
                        if (builderParamName == null) {
                            builderParamName = uniqueBuilderParamName(singleCtor);
                            updatedCtor = appendBuilderParam(updatedCtor, builderParamName);
                        }
                        for (J.VariableDeclarations.NamedVariable fieldVar : migratedFields) {
                            updatedCtor = appendFieldAssignment(updatedCtor, cd, fieldVar, builderParamName, classIndent);
                        }
                        replaceStatement(updatedStatements, singleCtor.getId(), updatedCtor);
                        maybeAddImport(REST_TEMPLATE_BUILDER_FQN);
                    }
                }

                // Case 1B: Assignment to RestTemplate field inside single constructor
                if (constructors.size() == 1) {
                    J.MethodDeclaration currentCtor = findById(updatedStatements, constructors.get(0).getId());
                    if (currentCtor != null && currentCtor.getBody() != null) {
                        J.MethodDeclaration updatedCtor = migrateConstructorAssignments(
                                currentCtor, restTemplateFields, mutatedFields);
                        if (updatedCtor != currentCtor) {
                            replaceStatement(updatedStatements, currentCtor.getId(), updatedCtor);
                            changed = true;
                            maybeAddImport(REST_TEMPLATE_BUILDER_FQN);
                        }
                    }
                }
            }

            // Case 1C: @Bean methods returning zero-arg new RestTemplate()
            if (springBean) {
                for (int i = 0; i < updatedStatements.size(); i++) {
                    Statement st = updatedStatements.get(i);
                    if (st instanceof J.MethodDeclaration md
                            && !md.isConstructor()
                            && isBeanMethod(md)
                            && md.getBody() != null) {
                        J.MethodDeclaration updatedBean = migrateBeanMethod(md);
                        if (updatedBean != md) {
                            updatedStatements.set(i, updatedBean);
                            changed = true;
                            maybeAddImport(REST_TEMPLATE_BUILDER_FQN);
                        }
                    }
                }
            }

            if (changed) {
                return cd.withBody(cd.getBody().withStatements(updatedStatements));
            }
            return cd;
        }

        private J.MethodDeclaration migrateConstructorAssignments(
                J.MethodDeclaration ctor,
                Map<String, J.VariableDeclarations.NamedVariable> fields,
                Set<String> mutatedFields) {
            List<Statement> bodyStmts = new ArrayList<>(ctor.getBody().getStatements());
            boolean ctorChanged = false;
            String builderParamName = findBuilderParamName(ctor);
            J.VariableDeclarations.NamedVariable existingBuilderVar = findBuilderParamVar(ctor);

            List<Integer> matchingIndices = new ArrayList<>();
            for (int i = 0; i < bodyStmts.size(); i++) {
                Statement st = bodyStmts.get(i);
                if (st instanceof J.Assignment assign) {
                    String targetField = extractTargetFieldName(assign.getVariable());
                    if (targetField != null
                            && fields.containsKey(targetField)
                            && !mutatedFields.contains(targetField)
                            && assign.getAssignment() instanceof J.NewClass nc
                            && isZeroArgRestTemplate(nc)
                            && !ReviewMarkers.isAlreadyMarked(nc, null)
                            && !ReviewMarkers.hasReviewComment(assign.getPadding().getAssignment().getBefore())) {
                        matchingIndices.add(i);
                    }
                }
            }

            if (matchingIndices.isEmpty()) {
                return ctor;
            }

            J.MethodDeclaration updated = ctor;
            if (builderParamName == null) {
                builderParamName = uniqueBuilderParamName(ctor);
                updated = appendBuilderParam(updated, builderParamName);
                existingBuilderVar = findBuilderParamVar(updated);
            }

            for (int idx : matchingIndices) {
                J.Assignment assign = (J.Assignment) bodyStmts.get(idx);
                J.MethodInvocation buildCall = createBuildCall(
                        builderParamName,
                        existingBuilderVar != null ? existingBuilderVar.getVariableType() : null,
                        assign.getAssignment().getPrefix()
                );
                bodyStmts.set(idx, assign.withAssignment(buildCall));
                ctorChanged = true;
            }

            return ctorChanged ? updated.withBody(updated.getBody().withStatements(bodyStmts)) : ctor;
        }

        private J.MethodDeclaration migrateBeanMethod(J.MethodDeclaration md) {
            List<Statement> bodyStmts = new ArrayList<>(md.getBody().getStatements());
            int returnIndex = -1;
            J.Return targetReturn = null;
            for (int i = 0; i < bodyStmts.size(); i++) {
                if (bodyStmts.get(i) instanceof J.Return ret
                        && ret.getExpression() instanceof J.NewClass nc
                        && isZeroArgRestTemplate(nc)
                        && !ReviewMarkers.isAlreadyMarked(nc, null)
                        && !ReviewMarkers.hasReviewComment(ret.getPrefix())) {
                    returnIndex = i;
                    targetReturn = ret;
                    break;
                }
            }
            if (targetReturn == null) {
                return md;
            }

            J.MethodDeclaration updated = md;
            String builderParamName = findBuilderParamName(md);
            if (builderParamName == null) {
                builderParamName = uniqueBuilderParamName(md);
                updated = appendBuilderParam(updated, builderParamName);
            }
            J.VariableDeclarations.NamedVariable builderVar = findBuilderParamVar(updated);
            J.MethodInvocation buildCall = createBuildCall(
                    builderParamName,
                    builderVar != null ? builderVar.getVariableType() : null,
                    targetReturn.getExpression().getPrefix()
            );
            bodyStmts.set(returnIndex, targetReturn.withExpression(buildCall));
            return updated.withBody(updated.getBody().withStatements(bodyStmts));
        }

        @Override
        public J.NewClass visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
            J.NewClass nc = super.visitNewClass(newClass, ctx);
            if (!isRestTemplateConstructor(nc)) {
                return nc;
            }
            String reason = isZeroArgRestTemplate(nc)
                    ? "Direct new RestTemplate() bypasses Spring Boot Micrometer instrumentation; inject RestTemplateBuilder manually"
                    : "Custom RestTemplate(...) constructor bypasses Spring Boot instrumentation; migrate manually using RestTemplateBuilder";
            return ReviewMarkers.markForManualReview(nc, getCursor(), reason);
        }

        private static boolean isSpringBean(J.ClassDeclaration cd) {
            for (J.Annotation ann : cd.getLeadingAnnotations()) {
                for (String fqn : SPRING_BEAN_ANNOTATIONS) {
                    if (TypeUtils.isOfClassType(ann.getType(), fqn)) {
                        return true;
                    }
                }
            }
            return false;
        }

        private static boolean isBeanMethod(J.MethodDeclaration md) {
            for (J.Annotation ann : md.getLeadingAnnotations()) {
                if (TypeUtils.isOfClassType(ann.getType(), BEAN_ANNOTATION_FQN)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean isRestTemplateType(J.VariableDeclarations vd) {
            if (TypeUtils.isOfClassType(vd.getType(), REST_TEMPLATE_FQN)) {
                return true;
            }
            return vd.getTypeExpression() != null && TypeUtils.isOfClassType(vd.getTypeExpression().getType(), REST_TEMPLATE_FQN);
        }

        private static boolean isRestTemplateConstructor(J.NewClass nc) {
            if (TypeUtils.isOfClassType(nc.getType(), REST_TEMPLATE_FQN)) {
                return true;
            }
            return nc.getClazz() != null && TypeUtils.isOfClassType(nc.getClazz().getType(), REST_TEMPLATE_FQN);
        }

        private static boolean isZeroArgRestTemplate(J.NewClass nc) {
            if (!isRestTemplateConstructor(nc)) {
                return false;
            }
            List<Expression> args = nc.getArguments();
            return args.isEmpty() || (args.size() == 1 && args.get(0) instanceof J.Empty);
        }

        private static Set<String> findMutatedFields(J.MethodDeclaration method) {
            if (method.getBody() == null) {
                return Set.of();
            }
            Set<String> mutated = new HashSet<>();
            new JavaIsoVisitor<Set<String>>() {
                @Override
                public J.MethodInvocation visitMethodInvocation(J.MethodInvocation mi, Set<String> acc) {
                    if (MUTATION_METHODS.contains(mi.getSimpleName())) {
                        String target = extractTargetFieldName(mi.getSelect());
                        if (target != null) {
                            acc.add(target);
                        }
                    }
                    return super.visitMethodInvocation(mi, acc);
                }
            }.visit(method.getBody(), mutated);
            return mutated;
        }

        private static String extractTargetFieldName(Expression expr) {
            if (expr instanceof J.Identifier id) {
                return id.getSimpleName();
            }
            if (expr instanceof J.FieldAccess fa
                    && fa.getTarget() instanceof J.Identifier targetId
                    && "this".equals(targetId.getSimpleName())) {
                return fa.getSimpleName();
            }
            return null;
        }

        private static String findBuilderParamName(J.MethodDeclaration md) {
            J.VariableDeclarations.NamedVariable nv = findBuilderParamVar(md);
            return nv != null ? nv.getSimpleName() : null;
        }

        private static J.VariableDeclarations.NamedVariable findBuilderParamVar(J.MethodDeclaration md) {
            for (Statement st : md.getParameters()) {
                if (st instanceof J.VariableDeclarations vd
                        && (TypeUtils.isOfClassType(vd.getType(), REST_TEMPLATE_BUILDER_FQN)
                        || (vd.getTypeExpression() != null
                        && TypeUtils.isOfClassType(vd.getTypeExpression().getType(), REST_TEMPLATE_BUILDER_FQN)))
                        && !vd.getVariables().isEmpty()) {
                    return vd.getVariables().get(0);
                }
            }
            return null;
        }

        private static String uniqueBuilderParamName(J.MethodDeclaration md) {
            Set<String> existing = new HashSet<>();
            for (Statement st : md.getParameters()) {
                if (st instanceof J.VariableDeclarations vd) {
                    for (J.VariableDeclarations.NamedVariable nv : vd.getVariables()) {
                        existing.add(nv.getSimpleName());
                    }
                }
            }
            String base = "restTemplateBuilder";
            if (!existing.contains(base)) {
                return base;
            }
            int i = 2;
            while (existing.contains(base + i)) {
                i++;
            }
            return base + i;
        }

        private static J.MethodDeclaration appendBuilderParam(J.MethodDeclaration md, String paramName) {
            J.VariableDeclarations param = (J.VariableDeclarations) refreshIds(Prototypes.BUILDER_PARAM);
            J.VariableDeclarations.NamedVariable nv = param.getVariables().get(0);
            JavaType.Variable varType = nv.getVariableType();
            if (varType != null) {
                varType = varType.withName(paramName);
                if (md.getMethodType() != null) {
                    varType = varType.withOwner(md.getMethodType());
                }
            }
            nv = nv.withName(nv.getName().withSimpleName(paramName).withFieldType(varType))
                    .withVariableType(varType);
            param = param.withVariables(List.of(nv));

            JContainer<Statement> paramsContainer = md.getPadding().getParameters();
            List<JRightPadded<Statement>> paddedParams = new ArrayList<>(paramsContainer.getPadding().getElements());
            boolean hasRealParams = !paddedParams.isEmpty() && !(paddedParams.get(0).getElement() instanceof J.Empty);
            if (!hasRealParams) {
                paddedParams.clear();
                paddedParams.add(JRightPadded.build(param.withPrefix(Space.EMPTY)));
            } else {
                paddedParams.add(JRightPadded.build(param.withPrefix(Space.SINGLE_SPACE)));
            }

            J.MethodDeclaration updated = md.getPadding().withParameters(
                    JContainer.build(paramsContainer.getBefore(), paddedParams, paramsContainer.getMarkers())
            );
            if (updated.getMethodType() != null) {
                JavaType.Method mt = updated.getMethodType();
                List<String> names = new ArrayList<>(mt.getParameterNames());
                names.add(paramName);
                List<JavaType> types = new ArrayList<>(mt.getParameterTypes());
                types.add(Prototypes.BUILDER_TYPE);
                JavaType.Method newMt = mt.withParameterNames(names).withParameterTypes(types);
                updated = updated
                        .withName(updated.getName().withType(newMt))
                        .withMethodType(newMt);
            }
            return updated;
        }

        private static J.MethodDeclaration createConstructor(
                J.ClassDeclaration cd,
                List<J.VariableDeclarations.NamedVariable> fields,
                String classIndent) {
            J.MethodDeclaration ctor = (J.MethodDeclaration) refreshIds(Prototypes.CONSTRUCTOR);
            JavaType.FullyQualified classType = TypeUtils.asFullyQualified(cd.getType());

            JavaType.Method ctorMethodType = ctor.getMethodType();
            if (ctorMethodType != null && classType != null) {
                ctorMethodType = new JavaType.Method(
                        null,
                        ctorMethodType.getFlagsBitMap(),
                        classType,
                        "<constructor>",
                        classType,
                        ctorMethodType.getParameterNames(),
                        ctorMethodType.getParameterTypes(),
                        ctorMethodType.getThrownExceptions(),
                        ctorMethodType.getAnnotations(),
                        ctorMethodType.getDefaultValue(),
                        ctorMethodType.getDeclaredFormalTypeNames()
                );
            }

            J.VariableDeclarations param = (J.VariableDeclarations) ctor.getParameters().get(0);
            J.VariableDeclarations.NamedVariable paramNv = param.getVariables().get(0);
            JavaType.Variable paramVarType = paramNv.getVariableType();
            if (paramVarType != null && ctorMethodType != null) {
                paramVarType = paramVarType.withOwner(ctorMethodType);
                paramNv = paramNv.withName(paramNv.getName().withFieldType(paramVarType))
                        .withVariableType(paramVarType);
                param = param.withVariables(List.of(paramNv));
            }

            String stmtIndent = classIndent + "    ";
            List<Statement> assignments = new ArrayList<>();
            for (J.VariableDeclarations.NamedVariable fieldVar : fields) {
                assignments.add(createFieldAssignment(cd, fieldVar, paramNv.getSimpleName(), paramVarType, "\n" + stmtIndent));
            }

            J.Block body = ctor.getBody()
                    .withStatements(assignments)
                    .withEnd(Space.format("\n" + classIndent));

            ctor = ctor
                    .withPrefix(Space.format("\n\n" + classIndent))
                    .withName(ctor.getName().withSimpleName(cd.getSimpleName()).withType(ctorMethodType))
                    .withParameters(List.of(param))
                    .withBody(body)
                    .withMethodType(ctorMethodType);

            return ctor;
        }

        private static J.MethodDeclaration appendFieldAssignment(
                J.MethodDeclaration ctor,
                J.ClassDeclaration cd,
                J.VariableDeclarations.NamedVariable fieldVar,
                String builderParamName,
                String classIndent) {
            J.VariableDeclarations.NamedVariable builderVar = findBuilderParamVar(ctor);
            JavaType.Variable builderVarType = builderVar != null ? builderVar.getVariableType() : null;
            String stmtIndent = ctor.getBody().getStatements().stream()
                    .findFirst()
                    .map(s -> s.getPrefix().getIndent())
                    .filter(s -> !s.isEmpty())
                    .orElse(classIndent + "    ");

            J.Assignment assignment = createFieldAssignment(
                    cd, fieldVar, builderParamName, builderVarType, "\n" + stmtIndent);

            List<Statement> stmts = new ArrayList<>(ctor.getBody().getStatements());
            stmts.add(assignment);
            return ctor.withBody(ctor.getBody().withStatements(stmts));
        }

        private static J.Assignment createFieldAssignment(
                J.ClassDeclaration cd,
                J.VariableDeclarations.NamedVariable fieldVar,
                String builderParamName,
                JavaType.Variable builderVarType,
                String prefix) {
            J.Assignment assign = (J.Assignment) refreshIds(Prototypes.FIELD_ASSIGNMENT);
            JavaType.FullyQualified classType = TypeUtils.asFullyQualified(cd.getType());

            J.FieldAccess fa = (J.FieldAccess) assign.getVariable();
            if (classType != null && fa.getTarget() instanceof J.Identifier thisId) {
                fa = fa.withTarget(thisId.withType(classType));
            }
            J.Identifier fieldId = fa.getName()
                    .withSimpleName(fieldVar.getSimpleName())
                    .withType(fieldVar.getType())
                    .withFieldType(fieldVar.getVariableType());
            fa = fa.withName(fieldId).withType(fieldVar.getType());

            J.MethodInvocation buildCall = createBuildCall(builderParamName, builderVarType, Space.SINGLE_SPACE);

            return assign
                    .withPrefix(Space.format(prefix))
                    .withVariable(fa)
                    .withAssignment(buildCall)
                    .withType(fieldVar.getType());
        }

        private static J.MethodInvocation createBuildCall(
                String builderParamName,
                JavaType.Variable builderVarType,
                Space prefix) {
            J.MethodInvocation buildCall = (J.MethodInvocation) refreshIds(Prototypes.BUILD_CALL);
            J.Identifier select = (J.Identifier) buildCall.getSelect();
            select = select.withSimpleName(builderParamName);
            if (builderVarType != null) {
                select = select.withFieldType(builderVarType);
            }
            return buildCall.withPrefix(prefix).withSelect(select);
        }

        private static int findConstructorInsertIndex(List<Statement> statements) {
            int lastFieldIdx = -1;
            for (int i = 0; i < statements.size(); i++) {
                if (statements.get(i) instanceof J.VariableDeclarations) {
                    lastFieldIdx = i;
                }
            }
            return lastFieldIdx + 1;
        }

        private static void replaceStatement(List<Statement> statements, UUID id, Statement replacement) {
            for (int i = 0; i < statements.size(); i++) {
                if (statements.get(i).getId().equals(id)) {
                    statements.set(i, replacement);
                    return;
                }
            }
        }

        private static J.MethodDeclaration findById(List<Statement> statements, UUID id) {
            for (Statement st : statements) {
                if (st.getId().equals(id) && st instanceof J.MethodDeclaration md) {
                    return md;
                }
            }
            return null;
        }

        private static J refreshIds(J tree) {
            return new JavaIsoVisitor<Integer>() {
                @Override
                public J visit(Tree t, Integer p) {
                    J visited = super.visit(t, p);
                    return visited != null ? visited.withId(UUID.randomUUID()) : null;
                }
            }.visitNonNull(tree, 0);
        }
    }
}
