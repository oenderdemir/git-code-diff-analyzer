package com.example.diffanalyzer.service;

import com.example.diffanalyzer.config.AnalysisProperties;
import com.example.diffanalyzer.exception.DiffAnalysisException;
import com.example.diffanalyzer.model.enumtype.ChangeType;
import com.example.diffanalyzer.model.enumtype.ImportanceLevel;
import com.example.diffanalyzer.model.internal.ParsedClass;
import com.example.diffanalyzer.model.request.DiffRequest;
import com.example.diffanalyzer.model.response.CodeChange;
import com.example.diffanalyzer.model.response.DiffReportResponse;
import com.example.diffanalyzer.model.response.FileDiffResult;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.diff.DiffEntry;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Coordinates repository diff detection, AST analysis, and report generation.
 */
@Service
@RequiredArgsConstructor
public class DiffOrchestratorService {

    private static final Pattern MULTI_STAR = Pattern.compile("\\*\\*");
    private static final Pattern SINGLE_STAR = Pattern.compile("(?<!\\.)\\*");
    private static final Pattern QUESTION_MARK = Pattern.compile("\\?");
    private static final List<String> JAVA_SOURCE_ROOTS = List.of(
            "/src/main/java/",
            "/src/test/java/",
            "/src/generated/java/",
            "/src/integrationTest/java/");

    private final AnalysisProperties analysisProperties;
    private final GitDiffService gitDiffService;
    private final AdvancedGumTreeAnalysisService advancedGumTreeAnalysisService;
    private final com.example.diffanalyzer.parser.JavaStructureExtractor javaStructureExtractor;
    private final ReportBuilderService reportBuilderService;

    public DiffReportResponse analyze(DiffRequest request) {
        DiffRequest normalizedRequest = normalizeRequest(request);
        validateRequest(normalizedRequest);

        List<GitDiffService.ChangedJavaFile> changedFiles = gitDiffService.getChangedJavaFiles(
                normalizedRequest.getRepoPath(),
                normalizedRequest.getOldRevision(),
                normalizedRequest.getNewRevision());

        List<AnalysisCandidate> candidates = changedFiles.stream()
                .filter(changedFile -> !shouldExclude(changedFile, normalizedRequest))
                .map(changedFile -> toAnalysisCandidate(changedFile, normalizedRequest))
                .toList();

        List<FileDiffResult> fileDiffResults = normalizeMoveCandidates(candidates, normalizedRequest).stream()
                .sorted(Comparator.comparing(AnalysisCandidate::reportPath))
                .map(candidate -> analyzeCandidate(candidate, normalizedRequest))
                .toList();

        return reportBuilderService.buildReport(fileDiffResults);
    }

    private DiffRequest normalizeRequest(DiffRequest request) {
        return DiffRequest.builder()
                .repoPath(request.getRepoPath())
                .oldRevision(request.getOldRevision())
                .newRevision(request.getNewRevision())
                .javaVersion(analysisProperties.resolveJavaVersion(request.getJavaVersion()))
                .ignoreImports(request.isIgnoreImports())
                .ignoreComments(request.isIgnoreComments())
                .ignoreWhitespace(request.isIgnoreWhitespace())
                .ignoreGeneratedSources(request.isIgnoreGeneratedSources())
                .detectMoves(request.isDetectMoves())
                .excludePathPatterns(new ArrayList<>(analysisProperties.resolveExcludePathPatterns(request.getExcludePathPatterns())))
                .excludeFileNamePatterns(new ArrayList<>(analysisProperties.resolveExcludeFileNamePatterns(request.getExcludeFileNamePatterns())))
                .build();
    }

    private void validateRequest(DiffRequest request) {
        Path repoPath = Path.of(request.getRepoPath()).toAbsolutePath().normalize();
        if (!Files.exists(repoPath)) {
            throw new DiffAnalysisException("Repository path does not exist: " + request.getRepoPath(), HttpStatus.BAD_REQUEST);
        }
        if (!Files.isDirectory(repoPath)) {
            throw new DiffAnalysisException("Repository path must be a directory: " + request.getRepoPath(), HttpStatus.BAD_REQUEST);
        }
    }

    private String readContentForSide(DiffRequest request, GitDiffService.ChangedJavaFile changedFile, boolean oldSide) {
        if (oldSide) {
            if (changedFile.changeType() == DiffEntry.ChangeType.ADD || changedFile.oldPath() == null) {
                return "";
            }
            return gitDiffService.readFileContent(request.getRepoPath(), request.getOldRevision(), changedFile.oldPath());
        }

        if (changedFile.changeType() == DiffEntry.ChangeType.DELETE || changedFile.newPath() == null) {
            return "";
        }
        return gitDiffService.readFileContent(request.getRepoPath(), request.getNewRevision(), changedFile.newPath());
    }

    private FileDiffResult analyzeCandidate(AnalysisCandidate candidate, DiffRequest request) {
        FileDiffResult result = advancedGumTreeAnalysisService.analyze(
                candidate.reportPath(),
                candidate.oldContent(),
                candidate.newContent(),
                request);

        if (!candidate.syntheticChanges().isEmpty()) {
            List<CodeChange> mergedChanges = new ArrayList<>(candidate.syntheticChanges());
            mergedChanges.addAll(result.getChanges());
            result.setChanges(mergedChanges);

            ImportanceLevel syntheticImportance = ImportanceLevel.fromScore(candidate.syntheticChanges().stream()
                    .map(CodeChange::getScore)
                    .max(Integer::compareTo)
                    .orElse(0));
            result.setImportance(ImportanceLevel.max(result.getImportance(), syntheticImportance));
        }

        return result;
    }

    private AnalysisCandidate toAnalysisCandidate(GitDiffService.ChangedJavaFile changedFile, DiffRequest request) {
        String oldContent = readContentForSide(request, changedFile, true);
        String newContent = readContentForSide(request, changedFile, false);
        List<CodeChange> syntheticChanges = request.isDetectMoves()
                ? detectRefactorChanges(changedFile.oldPath(), changedFile.newPath(), oldContent, newContent, request)
                : List.of();

        return new AnalysisCandidate(
                changedFile.resolvedPath(),
                changedFile.oldPath(),
                changedFile.newPath(),
                oldContent,
                newContent,
                changedFile.changeType(),
                syntheticChanges);
    }

    private List<AnalysisCandidate> normalizeMoveCandidates(List<AnalysisCandidate> candidates, DiffRequest request) {
        if (!request.isDetectMoves()) {
            return candidates;
        }

        List<AnalysisCandidate> remainingAdds = candidates.stream()
                .filter(candidate -> candidate.changeType() == DiffEntry.ChangeType.ADD)
                .collect(Collectors.toCollection(ArrayList::new));
        List<AnalysisCandidate> remainingDeletes = candidates.stream()
                .filter(candidate -> candidate.changeType() == DiffEntry.ChangeType.DELETE)
                .collect(Collectors.toCollection(ArrayList::new));
        List<AnalysisCandidate> normalized = candidates.stream()
                .filter(candidate -> candidate.changeType() != DiffEntry.ChangeType.ADD
                        && candidate.changeType() != DiffEntry.ChangeType.DELETE)
                .collect(Collectors.toCollection(ArrayList::new));

        Set<AnalysisCandidate> consumedAdds = new HashSet<>();
        for (AnalysisCandidate deletedCandidate : remainingDeletes) {
            AnalysisCandidate matchedAdd = findBestMoveTarget(deletedCandidate, remainingAdds, consumedAdds, request);
            if (matchedAdd == null) {
                normalized.add(deletedCandidate);
                continue;
            }

            consumedAdds.add(matchedAdd);
            List<CodeChange> syntheticChanges = detectRefactorChanges(
                    deletedCandidate.oldPath(),
                    matchedAdd.newPath(),
                    deletedCandidate.oldContent(),
                    matchedAdd.newContent(),
                    request);

            normalized.add(new AnalysisCandidate(
                    matchedAdd.reportPath(),
                    deletedCandidate.oldPath(),
                    matchedAdd.newPath(),
                    deletedCandidate.oldContent(),
                    matchedAdd.newContent(),
                    DiffEntry.ChangeType.RENAME,
                    syntheticChanges));
        }

        remainingAdds.stream()
                .filter(candidate -> !consumedAdds.contains(candidate))
                .forEach(normalized::add);

        return normalized;
    }

    private AnalysisCandidate findBestMoveTarget(
            AnalysisCandidate deletedCandidate,
            List<AnalysisCandidate> addCandidates,
            Set<AnalysisCandidate> consumedAdds,
            DiffRequest request) {
        return addCandidates.stream()
                .filter(candidate -> !consumedAdds.contains(candidate))
                .max(Comparator.comparingInt(candidate -> moveCandidateScore(deletedCandidate, candidate, request)))
                .filter(candidate -> moveCandidateScore(deletedCandidate, candidate, request) >= 6)
                .orElse(null);
    }

    private int moveCandidateScore(AnalysisCandidate deletedCandidate, AnalysisCandidate addedCandidate, DiffRequest request) {
        StructureFingerprint oldFingerprint = createFingerprint(deletedCandidate.oldContent(), request);
        StructureFingerprint newFingerprint = createFingerprint(addedCandidate.newContent(), request);
        Set<String> commonClasses = intersection(oldFingerprint.classNames(), newFingerprint.classNames());
        int score = commonClasses.size() * 4;
        score += intersection(oldFingerprint.methodSignatures(), newFingerprint.methodSignatures()).size() * 2;
        score += intersection(oldFingerprint.fieldNames(), newFingerprint.fieldNames()).size();
        score += intersection(oldFingerprint.methodBodyHashes(), newFingerprint.methodBodyHashes()).size() * 2;
        score += relativePathSimilarity(deletedCandidate.oldPath(), addedCandidate.newPath(), oldFingerprint, newFingerprint);
        if (Objects.equals(fileNameOf(deletedCandidate.oldPath()), fileNameOf(addedCandidate.newPath()))) {
            score += 2;
        }
        return score;
    }

    private List<CodeChange> detectRefactorChanges(
            String oldPath,
            String newPath,
            String oldContent,
            String newContent,
            DiffRequest request) {
        if (oldPath == null || newPath == null || normalizePath(oldPath).equals(normalizePath(newPath))) {
            return List.of();
        }

        StructureFingerprint oldFingerprint = createFingerprint(oldContent, request);
        StructureFingerprint newFingerprint = createFingerprint(newContent, request);
        Set<String> commonClasses = intersection(oldFingerprint.classNames(), newFingerprint.classNames());
        boolean structurallyRelated = moveCandidateScore(
                new AnalysisCandidate(newPath, oldPath, newPath, oldContent, newContent, DiffEntry.ChangeType.RENAME, List.of()),
                new AnalysisCandidate(newPath, oldPath, newPath, oldContent, newContent, DiffEntry.ChangeType.RENAME, List.of()),
                request) >= 4;
        if (commonClasses.isEmpty() && !structurallyRelated) {
            return List.of();
        }

        String oldPrimaryClass = oldFingerprint.primaryClassName();
        String newPrimaryClass = newFingerprint.primaryClassName();
        String target = !commonClasses.isEmpty()
                ? commonClasses.iterator().next()
                : (newPrimaryClass.isBlank() ? oldPrimaryClass : newPrimaryClass);
        List<CodeChange> changes = new ArrayList<>();
        String oldModule = extractModuleName(oldPath);
        String newModule = extractModuleName(newPath);
        if (!Objects.equals(oldModule, newModule) && (!oldModule.isBlank() || !newModule.isBlank())) {
            changes.add(CodeChange.builder()
                    .type(ChangeType.MODULE_CHANGED)
                    .target(target)
                    .oldValue(oldModule)
                    .newValue(newModule)
                    .score(3)
                    .build());
        }
        if (!Objects.equals(oldFingerprint.packageName(), newFingerprint.packageName())) {
            changes.add(CodeChange.builder()
                    .type(ChangeType.PACKAGE_CHANGED)
                    .target(target)
                    .oldValue(oldFingerprint.packageName())
                    .newValue(newFingerprint.packageName())
                    .score(3)
                    .build());
        }
        if (commonClasses.isEmpty() || !Objects.equals(oldPrimaryClass, newPrimaryClass)) {
            changes.add(CodeChange.builder()
                    .type(ChangeType.CLASS_RENAMED)
                    .target(target)
                    .oldValue(oldPrimaryClass)
                    .newValue(newPrimaryClass)
                    .score(4)
                    .build());
        } else if (changes.isEmpty()) {
            changes.add(CodeChange.builder()
                    .type(ChangeType.CLASS_MOVED)
                    .target(target)
                    .oldValue(oldPath)
                    .newValue(newPath)
                    .score(3)
                    .build());
        }
        return changes;
    }

    private StructureFingerprint createFingerprint(String sourceCode, DiffRequest request) {
        List<ParsedClass> classes = javaStructureExtractor.extractClasses(sourceCode, request.getJavaVersion());
        Set<String> classNames = classes.stream()
                .map(ParsedClass::getName)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> methodSignatures = classes.stream()
                .flatMap(parsedClass -> parsedClass.getMethods().stream())
                .map(com.example.diffanalyzer.model.internal.ParsedMethod::getSignature)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> fieldNames = classes.stream()
                .flatMap(parsedClass -> parsedClass.getFields().stream())
                .map(com.example.diffanalyzer.model.internal.ParsedField::getName)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> methodBodyHashes = classes.stream()
                .flatMap(parsedClass -> parsedClass.getMethods().stream())
                .map(method -> Integer.toHexString(Objects.hash(method.getBody())))
                .collect(Collectors.toCollection(TreeSet::new));
        String packageName = javaStructureExtractor.extractPackageName(sourceCode, request.getJavaVersion());
        String primaryClassName = classNames.stream().findFirst().orElse("");
        return new StructureFingerprint(classNames, methodSignatures, fieldNames, methodBodyHashes, packageName, primaryClassName);
    }

    private boolean shouldExclude(GitDiffService.ChangedJavaFile changedFile, DiffRequest request) {
        return matchesExcludedPattern(changedFile.resolvedPath(), request)
                || matchesExcludedPattern(changedFile.oldPath(), request)
                || matchesExcludedFileNamePattern(changedFile.resolvedPath(), request)
                || matchesExcludedFileNamePattern(changedFile.oldPath(), request)
                || (request.isIgnoreGeneratedSources()
                && (isGeneratedSource(changedFile.resolvedPath(), request) || isGeneratedSource(changedFile.oldPath(), request)));
    }

    private boolean matchesExcludedPattern(String path, DiffRequest request) {
        if (path == null || request.getExcludePathPatterns() == null || request.getExcludePathPatterns().isEmpty()) {
            return false;
        }
        String normalizedPath = normalizePath(path);
        return request.getExcludePathPatterns().stream()
                .filter(Objects::nonNull)
                .map(this::globToRegex)
                .anyMatch(normalizedPath::matches);
    }

    private boolean matchesExcludedFileNamePattern(String path, DiffRequest request) {
        if (path == null || request.getExcludeFileNamePatterns() == null || request.getExcludeFileNamePatterns().isEmpty()) {
            return false;
        }
        String fileName = fileNameOf(path);
        if (fileName.isBlank()) {
            return false;
        }
        return request.getExcludeFileNamePatterns().stream()
                .filter(Objects::nonNull)
                .map(this::globToRegex)
                .anyMatch(fileName::matches);
    }

    private boolean isGeneratedSource(String path, DiffRequest request) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String normalizedPath = normalizePath(path);
        return normalizedPath.startsWith("src/generated/")
                || normalizedPath.contains("/src/generated/")
                || normalizedPath.contains("/generated/java/")
                || normalizedPath.contains("/generated-sources/")
                || normalizedPath.contains("/build/generated/")
                || normalizedPath.contains("/target/generated-sources/")
                || matchesExcludedFileNamePattern(path, request);
    }

    private String globToRegex(String pattern) {
        String normalized = pattern.replace('\\', '/');
        String escaped = normalized
                .replace(".", "\\.")
                .replace("+", "\\+")
                .replace("(", "\\(")
                .replace(")", "\\)")
                .replace("{", "\\{")
                .replace("}", "\\}")
                .replace("^", "\\^")
                .replace("$", "\\$")
                .replace("|", "\\|");
        escaped = MULTI_STAR.matcher(escaped).replaceAll("§§DOUBLESTAR§§");
        escaped = SINGLE_STAR.matcher(escaped).replaceAll("[^/]*");
        escaped = QUESTION_MARK.matcher(escaped).replaceAll("[^/]");
        escaped = escaped.replace("§§DOUBLESTAR§§", ".*");
        return "^" + escaped + "$";
    }

    private Set<String> intersection(Set<String> first, Set<String> second) {
        return first.stream()
                .filter(second::contains)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private String normalizePath(String path) {
        return path.replace('\\', '/');
    }

    private int relativePathSimilarity(
            String oldPath,
            String newPath,
            StructureFingerprint oldFingerprint,
            StructureFingerprint newFingerprint) {
        SourcePathInfo oldInfo = extractSourcePathInfo(oldPath);
        SourcePathInfo newInfo = extractSourcePathInfo(newPath);
        int score = 0;

        if (!oldInfo.relativePath().isBlank() && oldInfo.relativePath().equals(newInfo.relativePath())) {
            score += 6;
        }
        if (!oldInfo.sourceRoot().isBlank() && oldInfo.sourceRoot().equals(newInfo.sourceRoot())) {
            score += 2;
        }
        if (!oldInfo.relativeDirectory().isBlank() && oldInfo.relativeDirectory().equals(newInfo.relativeDirectory())) {
            score += 2;
        }
        if (!oldFingerprint.packageName().isBlank() && oldFingerprint.packageName().equals(newFingerprint.packageName())) {
            score += 3;
        }
        if (!oldFingerprint.primaryClassName().isBlank()
                && oldFingerprint.primaryClassName().equals(newFingerprint.primaryClassName())) {
            score += 3;
        }
        if (!oldInfo.moduleName().isBlank() && !newInfo.moduleName().isBlank() && !oldInfo.moduleName().equals(newInfo.moduleName())) {
            score += 1;
        }

        return score;
    }

    private String extractModuleName(String path) {
        return extractSourcePathInfo(path).moduleName();
    }

    private SourcePathInfo extractSourcePathInfo(String path) {
        if (path == null || path.isBlank()) {
            return new SourcePathInfo("", "", "", "");
        }

        String normalizedPath = normalizePath(path);
        Optional<String> matchedRoot = JAVA_SOURCE_ROOTS.stream()
                .filter(normalizedPath::contains)
                .findFirst();
        if (matchedRoot.isEmpty()) {
            return new SourcePathInfo("", "", normalizedPath, directoryOf(normalizedPath));
        }

        String sourceRoot = matchedRoot.get();
        int rootIndex = normalizedPath.indexOf(sourceRoot);
        String moduleName = trimSlashes(normalizedPath.substring(0, rootIndex));
        String relativePath = trimSlashes(normalizedPath.substring(rootIndex + sourceRoot.length()));
        return new SourcePathInfo(moduleName, trimSlashes(sourceRoot), relativePath, directoryOf(relativePath));
    }

    private String directoryOf(String relativePath) {
        if (relativePath == null || relativePath.isBlank() || !relativePath.contains("/")) {
            return "";
        }
        return relativePath.substring(0, relativePath.lastIndexOf('/'));
    }

    private String trimSlashes(String value) {
        String trimmed = value == null ? "" : value;
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private String fileNameOf(String path) {
        return path == null ? "" : Path.of(path).getFileName().toString();
    }

    private record AnalysisCandidate(
            String reportPath,
            String oldPath,
            String newPath,
            String oldContent,
            String newContent,
            DiffEntry.ChangeType changeType,
            List<CodeChange> syntheticChanges) {
    }

    private record StructureFingerprint(
            Set<String> classNames,
            Set<String> methodSignatures,
            Set<String> fieldNames,
            Set<String> methodBodyHashes,
            String packageName,
            String primaryClassName) {
    }

    private record SourcePathInfo(
            String moduleName,
            String sourceRoot,
            String relativePath,
            String relativeDirectory) {
    }
}
