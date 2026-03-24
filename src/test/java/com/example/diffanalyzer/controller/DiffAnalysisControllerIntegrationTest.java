package com.example.diffanalyzer.controller;

import com.example.diffanalyzer.model.request.DiffRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration test covering the end-to-end diff analysis API.
 */
@SpringBootTest
@AutoConfigureMockMvc
class DiffAnalysisControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @TempDir
    Path tempDir;

    @Test
    void shouldDetectMethodBodyChangeBetweenTwoCommits() throws Exception {
        Path repoDir = tempDir.resolve("sample-repo");
        Files.createDirectories(repoDir);

        try (Git git = Git.init().setDirectory(repoDir.toFile()).call()) {
            Path javaFile = repoDir.resolve("src/main/java/com/example/SampleService.java");
            writeJavaFile(javaFile, firstVersion());
            git.add().addFilepattern(".").call();
            RevCommit firstCommit = git.commit()
                    .setMessage("Initial commit")
                    .setAuthor("Test", "test@example.com")
                    .call();

            writeJavaFile(javaFile, secondVersion());
            git.add().addFilepattern(".").call();
            RevCommit secondCommit = git.commit()
                    .setMessage("Update method body")
                    .setAuthor("Test", "test@example.com")
                    .call();

            DiffRequest request = DiffRequest.builder()
                    .repoPath(repoDir.toString())
                    .oldRevision(firstCommit.getName())
                    .newRevision(secondCommit.getName())
                    .javaVersion(8)
                    .ignoreImports(true)
                    .ignoreComments(true)
                    .ignoreWhitespace(true)
                    .build();

            mockMvc.perform(post("/api/diff/analyze")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.summary.totalFiles").value(1))
                    .andExpect(jsonPath("$.files[0].filePath").value("src/main/java/com/example/SampleService.java"))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("METHOD_BODY_CHANGED")))
                    .andExpect(jsonPath("$.files[0].changes[0].oldStartLine").value(5))
                    .andExpect(jsonPath("$.files[0].changes[0].oldEndLine").value(7))
                    .andExpect(jsonPath("$.files[0].changes[0].newStartLine").value(5))
                    .andExpect(jsonPath("$.files[0].changes[0].newEndLine").value(10))
                    .andExpect(jsonPath("$.highSignalFiles[0].filePath").value("src/main/java/com/example/SampleService.java"))
                    .andExpect(jsonPath("$.reviewAssessment.generalConclusion").isNotEmpty())
                    .andExpect(jsonPath("$.reviewAssessment.potentiallyCriticalChanges[0].filePath")
                            .value("src/main/java/com/example/SampleService.java"))
                    .andExpect(jsonPath("$.files[0].importance", anyOf(is("HIGH"), is("MEDIUM"))));
        }
    }

    @Test
    void shouldIgnoreGeneratedFilesAndCollapsePackageMove() throws Exception {
        Path repoDir = tempDir.resolve("refactor-repo");
        Files.createDirectories(repoDir);

        try (Git git = Git.init().setDirectory(repoDir.toFile()).call()) {
            Path oldController = repoDir.resolve("src/main/java/com/example/old/AuthController.java");
            writeJavaFile(oldController, oldControllerVersion());
            git.add().addFilepattern(".").call();
            RevCommit firstCommit = git.commit()
                    .setMessage("Initial package")
                    .setAuthor("Test", "test@example.com")
                    .call();

            git.rm().addFilepattern("src/main/java/com/example/old/AuthController.java").call();
            Path newController = repoDir.resolve("src/main/java/com/example/shared/AuthController.java");
            writeJavaFile(newController, newControllerVersion());
            Path generatedFile = repoDir.resolve("src/main/java/com/example/query/QAuthController.java");
            writeJavaFile(generatedFile, generatedVersion());

            git.add().addFilepattern(".").call();
            RevCommit secondCommit = git.commit()
                    .setMessage("Move package and add generated source")
                    .setAuthor("Test", "test@example.com")
                    .call();

            DiffRequest request = DiffRequest.builder()
                    .repoPath(repoDir.toString())
                    .oldRevision(firstCommit.getName())
                    .newRevision(secondCommit.getName())
                    .javaVersion(17)
                    .ignoreGeneratedSources(true)
                    .detectMoves(true)
                    .build();

            mockMvc.perform(post("/api/diff/analyze")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.summary.totalFiles").value(1))
                    .andExpect(jsonPath("$.files[0].filePath").value("src/main/java/com/example/shared/AuthController.java"))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("PACKAGE_CHANGED")))
                    .andExpect(jsonPath("$.reviewAssessment.refactorOrNoiseChanges[0].filePath")
                            .value("src/main/java/com/example/shared/AuthController.java"))
                    .andExpect(jsonPath("$.highSignalFiles[0].filePath").value("src/main/java/com/example/shared/AuthController.java"));
        }
    }

    @Test
    void shouldTreatMethodAndClassRenameAsRefactorInsteadOfCriticalBreak() throws Exception {
        Path repoDir = tempDir.resolve("rename-repo");
        Files.createDirectories(repoDir);

        try (Git git = Git.init().setDirectory(repoDir.toFile()).call()) {
            Path javaFile = repoDir.resolve("src/main/java/com/example/SampleService.java");
            writeJavaFile(javaFile, renameBeforeVersion());
            git.add().addFilepattern(".").call();
            RevCommit firstCommit = git.commit()
                    .setMessage("Initial rename baseline")
                    .setAuthor("Test", "test@example.com")
                    .call();

            writeJavaFile(javaFile, renameAfterVersion());
            git.add().addFilepattern(".").call();
            RevCommit secondCommit = git.commit()
                    .setMessage("Rename class and method")
                    .setAuthor("Test", "test@example.com")
                    .call();

            DiffRequest request = DiffRequest.builder()
                    .repoPath(repoDir.toString())
                    .oldRevision(firstCommit.getName())
                    .newRevision(secondCommit.getName())
                    .javaVersion(17)
                    .ignoreComments(true)
                    .ignoreWhitespace(true)
                    .build();

            MvcResult result = mockMvc.perform(post("/api/diff/analyze")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("CLASS_RENAMED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("METHOD_RENAMED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", not(hasItem("METHOD_ADDED"))))
                    .andExpect(jsonPath("$.files[0].changes[*].type", not(hasItem("METHOD_REMOVED"))))
                    .andReturn();

            JsonNode root = objectMapper.readTree(result.getResponse().getContentAsByteArray());
            String importance = root.path("files").get(0).path("importance").asText();
            org.junit.jupiter.api.Assertions.assertNotEquals("CRITICAL", importance);
        }
    }

    @Test
    void shouldIncreaseImportanceForSensitiveAnnotationChanges() throws Exception {
        Path repoDir = tempDir.resolve("annotation-repo");
        Files.createDirectories(repoDir);

        try (Git git = Git.init().setDirectory(repoDir.toFile()).call()) {
            Path javaFile = repoDir.resolve("src/main/java/com/example/PaymentService.java");
            writeJavaFile(javaFile, annotationBeforeVersion());
            git.add().addFilepattern(".").call();
            RevCommit firstCommit = git.commit()
                    .setMessage("Initial annotation baseline")
                    .setAuthor("Test", "test@example.com")
                    .call();

            writeJavaFile(javaFile, annotationAfterVersion());
            git.add().addFilepattern(".").call();
            RevCommit secondCommit = git.commit()
                    .setMessage("Add transactional and preauthorize")
                    .setAuthor("Test", "test@example.com")
                    .call();

            DiffRequest request = DiffRequest.builder()
                    .repoPath(repoDir.toString())
                    .oldRevision(firstCommit.getName())
                    .newRevision(secondCommit.getName())
                    .javaVersion(17)
                    .ignoreComments(true)
                    .ignoreWhitespace(true)
                    .build();

            MvcResult result = mockMvc.perform(post("/api/diff/analyze")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("ANNOTATION_CHANGED")))
                    .andExpect(jsonPath("$.files[0].importance", anyOf(is("HIGH"), is("CRITICAL"))))
                    .andReturn();

            JsonNode root = objectMapper.readTree(result.getResponse().getContentAsByteArray());
            boolean hasHighImpactAnnotationScore = false;
            for (JsonNode change : root.path("files").get(0).path("changes")) {
                if ("ANNOTATION_CHANGED".equals(change.path("type").asText()) && change.path("score").asInt() >= 8) {
                    hasHighImpactAnnotationScore = true;
                    break;
                }
            }
            org.junit.jupiter.api.Assertions.assertTrue(hasHighImpactAnnotationScore);
        }
    }

    @Test
    void shouldCollapseCrossModuleMoveIntoModuleAwareRefactorSignals() throws Exception {
        Path repoDir = tempDir.resolve("multimodule-repo");
        Files.createDirectories(repoDir);

        try (Git git = Git.init().setDirectory(repoDir.toFile()).call()) {
            Path oldJavaFile = repoDir.resolve("legacy-module/src/main/java/com/example/service/OrderService.java");
            writeJavaFile(oldJavaFile, multiModuleBeforeVersion());
            git.add().addFilepattern(".").call();
            RevCommit firstCommit = git.commit()
                    .setMessage("Initial single module layout")
                    .setAuthor("Test", "test@example.com")
                    .call();

            git.rm().addFilepattern("legacy-module/src/main/java/com/example/service/OrderService.java").call();
            Path newJavaFile = repoDir.resolve("shared-module/src/main/java/com/example/service/OrderManager.java");
            writeJavaFile(newJavaFile, multiModuleAfterVersion());
            git.add().addFilepattern(".").call();
            RevCommit secondCommit = git.commit()
                    .setMessage("Move code into shared module")
                    .setAuthor("Test", "test@example.com")
                    .call();

            DiffRequest request = DiffRequest.builder()
                    .repoPath(repoDir.toString())
                    .oldRevision(firstCommit.getName())
                    .newRevision(secondCommit.getName())
                    .javaVersion(17)
                    .detectMoves(true)
                    .ignoreComments(true)
                    .ignoreWhitespace(true)
                    .build();

            mockMvc.perform(post("/api/diff/analyze")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.summary.totalFiles").value(1))
                    .andExpect(jsonPath("$.files[0].filePath").value("shared-module/src/main/java/com/example/service/OrderManager.java"))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("MODULE_CHANGED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("CLASS_RENAMED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("METHOD_RENAMED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", not(hasItem("CLASS_ADDED"))))
                    .andExpect(jsonPath("$.files[0].changes[*].type", not(hasItem("CLASS_REMOVED"))));
        }
    }

    @Test
    void shouldTreatSameClassMovedAcrossModuleAndPackageAsRefactorNotAdd() throws Exception {
        Path repoDir = tempDir.resolve("module-package-move-repo");
        Files.createDirectories(repoDir);

        try (Git git = Git.init().setDirectory(repoDir.toFile()).call()) {
            Path oldJavaFile = repoDir.resolve("src/main/java/gov/xxx/util/A.java");
            writeJavaFile(oldJavaFile, sameClassBeforeVersion());
            git.add().addFilepattern(".").call();
            RevCommit firstCommit = git.commit()
                    .setMessage("Legacy layout")
                    .setAuthor("Test", "test@example.com")
                    .call();

            git.rm().addFilepattern("src/main/java/gov/xxx/util/A.java").call();
            Path newJavaFile = repoDir.resolve("core/src/main/java/gov/yyy/kubik/core/model/A.java");
            writeJavaFile(newJavaFile, sameClassAfterVersion());
            git.add().addFilepattern(".").call();
            RevCommit secondCommit = git.commit()
                    .setMessage("Move to module and package")
                    .setAuthor("Test", "test@example.com")
                    .call();

            DiffRequest request = DiffRequest.builder()
                    .repoPath(repoDir.toString())
                    .oldRevision(firstCommit.getName())
                    .newRevision(secondCommit.getName())
                    .javaVersion(17)
                    .detectMoves(true)
                    .ignoreComments(true)
                    .ignoreWhitespace(true)
                    .build();

            mockMvc.perform(post("/api/diff/analyze")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.summary.totalFiles").value(1))
                    .andExpect(jsonPath("$.files[0].filePath").value("core/src/main/java/gov/yyy/kubik/core/model/A.java"))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("MODULE_CHANGED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("PACKAGE_CHANGED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", anyOf(hasItem("CLASS_MOVED"), hasItem("CLASS_RENAMED"))))
                    .andExpect(jsonPath("$.files[0].changes[*].type", not(hasItem("CLASS_ADDED"))))
                    .andExpect(jsonPath("$.files[0].changes[*].type", not(hasItem("CLASS_REMOVED"))));
        }
    }

    @Test
    void shouldDetectCopyAddedWhenOldSourceStillExists() throws Exception {
        Path repoDir = tempDir.resolve("copy-added-repo");
        Files.createDirectories(repoDir);

        try (Git git = Git.init().setDirectory(repoDir.toFile()).call()) {
            Path oldJavaFile = repoDir.resolve("src/main/java/gov/xxx/util/A.java");
            writeJavaFile(oldJavaFile, sameClassBeforeVersion());
            git.add().addFilepattern(".").call();
            RevCommit firstCommit = git.commit()
                    .setMessage("Initial source")
                    .setAuthor("Test", "test@example.com")
                    .call();

            Path copiedJavaFile = repoDir.resolve("core/src/main/java/gov/yyy/kubik/core/model/A.java");
            writeJavaFile(copiedJavaFile, sameClassAfterVersion());
            git.add().addFilepattern(".").call();
            RevCommit secondCommit = git.commit()
                    .setMessage("Copy class into module")
                    .setAuthor("Test", "test@example.com")
                    .call();

            DiffRequest request = DiffRequest.builder()
                    .repoPath(repoDir.toString())
                    .oldRevision(firstCommit.getName())
                    .newRevision(secondCommit.getName())
                    .javaVersion(17)
                    .detectMoves(true)
                    .ignoreComments(true)
                    .ignoreWhitespace(true)
                    .build();

            mockMvc.perform(post("/api/diff/analyze")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.summary.totalFiles").value(1))
                    .andExpect(jsonPath("$.files[0].filePath").value("core/src/main/java/gov/yyy/kubik/core/model/A.java"))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("COPY_ADDED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("MODULE_CHANGED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("PACKAGE_CHANGED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", not(hasItem("CLASS_ADDED"))));
        }
    }

    @Test
    void shouldDetectMoveAndRefactoredForMovedClassWithBehaviorChange() throws Exception {
        Path repoDir = tempDir.resolve("move-and-refactor-repo");
        Files.createDirectories(repoDir);

        try (Git git = Git.init().setDirectory(repoDir.toFile()).call()) {
            Path oldJavaFile = repoDir.resolve("legacy-module/src/main/java/com/example/service/OrderService.java");
            writeJavaFile(oldJavaFile, multiModuleBeforeVersion());
            git.add().addFilepattern(".").call();
            RevCommit firstCommit = git.commit()
                    .setMessage("Initial legacy module")
                    .setAuthor("Test", "test@example.com")
                    .call();

            git.rm().addFilepattern("legacy-module/src/main/java/com/example/service/OrderService.java").call();
            Path newJavaFile = repoDir.resolve("shared-module/src/main/java/com/example/service/OrderManager.java");
            writeJavaFile(newJavaFile, multiModuleAfterVersionWithBehaviorChange());
            git.add().addFilepattern(".").call();
            RevCommit secondCommit = git.commit()
                    .setMessage("Move and refactor service")
                    .setAuthor("Test", "test@example.com")
                    .call();

            DiffRequest request = DiffRequest.builder()
                    .repoPath(repoDir.toString())
                    .oldRevision(firstCommit.getName())
                    .newRevision(secondCommit.getName())
                    .javaVersion(17)
                    .detectMoves(true)
                    .ignoreComments(true)
                    .ignoreWhitespace(true)
                    .build();

            mockMvc.perform(post("/api/diff/analyze")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.summary.totalFiles").value(1))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("MODULE_CHANGED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("CLASS_RENAMED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("METHOD_RENAMED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("METHOD_BODY_CHANGED")))
                    .andExpect(jsonPath("$.files[0].changes[*].type", hasItem("MOVE_AND_REFACTORED")));
        }
    }

    @Test
    void shouldExportAnalysisAsExcelWorkbook() throws Exception {
        Path repoDir = tempDir.resolve("excel-repo");
        Files.createDirectories(repoDir);

        try (Git git = Git.init().setDirectory(repoDir.toFile()).call()) {
            Path javaFile = repoDir.resolve("src/main/java/com/example/SampleService.java");
            writeJavaFile(javaFile, firstVersion());
            git.add().addFilepattern(".").call();
            RevCommit firstCommit = git.commit()
                    .setMessage("Initial commit")
                    .setAuthor("Test", "test@example.com")
                    .call();

            writeJavaFile(javaFile, secondVersion());
            git.add().addFilepattern(".").call();
            RevCommit secondCommit = git.commit()
                    .setMessage("Update method body")
                    .setAuthor("Test", "test@example.com")
                    .call();

            DiffRequest request = DiffRequest.builder()
                    .repoPath(repoDir.toString())
                    .oldRevision(firstCommit.getName())
                    .newRevision(secondCommit.getName())
                    .javaVersion(8)
                    .build();

            MvcResult result = mockMvc.perform(post("/api/diff/analyze/excel")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .andExpect(header().string("Content-Disposition", containsString("attachment; filename=\"diff-report-")))
                    .andReturn();

            byte[] content = result.getResponse().getContentAsByteArray();
            try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
                org.junit.jupiter.api.Assertions.assertTrue(content.length > 0);
                org.junit.jupiter.api.Assertions.assertNotNull(workbook.getSheet("Executive Summary"));
                org.junit.jupiter.api.Assertions.assertNotNull(workbook.getSheet("Summary"));
                org.junit.jupiter.api.Assertions.assertNotNull(workbook.getSheet("Review"));
                org.junit.jupiter.api.Assertions.assertNotNull(workbook.getSheet("Manual Validation"));
                org.junit.jupiter.api.Assertions.assertNotNull(workbook.getSheet("High Signal"));
                org.junit.jupiter.api.Assertions.assertNotNull(workbook.getSheet("Files"));
                org.junit.jupiter.api.Assertions.assertNotNull(workbook.getSheet("Changes"));
                org.junit.jupiter.api.Assertions.assertNotNull(workbook.getSheet("Files").getPaneInformation());
                org.junit.jupiter.api.Assertions.assertNotNull(workbook.getSheet("Changes").getPaneInformation());
                org.junit.jupiter.api.Assertions.assertTrue(workbook.getSheet("Files").getPaneInformation().isFreezePane());
                org.junit.jupiter.api.Assertions.assertEquals(1, workbook.getSheet("Files").getPaneInformation().getHorizontalSplitPosition());
                org.junit.jupiter.api.Assertions.assertEquals(0, workbook.getSheet("Files").getPaneInformation().getVerticalSplitPosition());
                org.junit.jupiter.api.Assertions.assertTrue(((XSSFSheet) workbook.getSheet("Files")).getCTWorksheet().isSetAutoFilter());
                org.junit.jupiter.api.Assertions.assertTrue(((XSSFSheet) workbook.getSheet("Changes")).getCTWorksheet().isSetAutoFilter());
                org.junit.jupiter.api.Assertions.assertEquals("!", workbook.getSheet("Files").getRow(1).getCell(0).getStringCellValue());
                org.junit.jupiter.api.Assertions.assertEquals("HIGH", workbook.getSheet("Files").getRow(1).getCell(2).getStringCellValue());
                org.junit.jupiter.api.Assertions.assertTrue(workbook.getSheet("Changes").getRow(1).getCell(5).getStringCellValue().contains("old: 5-7"));
                org.junit.jupiter.api.Assertions.assertEquals("General Conclusion",
                        workbook.getSheet("Executive Summary").getRow(1).getCell(0).getStringCellValue());
                org.junit.jupiter.api.Assertions.assertEquals("Validation Point",
                        workbook.getSheet("Manual Validation").getRow(0).getCell(1).getStringCellValue());
            }
        }
    }

    @Test
    void shouldExportAnalysisAsCsv() throws Exception {
        Path repoDir = tempDir.resolve("csv-repo");
        Files.createDirectories(repoDir);

        try (Git git = Git.init().setDirectory(repoDir.toFile()).call()) {
            Path javaFile = repoDir.resolve("src/main/java/com/example/SampleService.java");
            writeJavaFile(javaFile, firstVersion());
            git.add().addFilepattern(".").call();
            RevCommit firstCommit = git.commit()
                    .setMessage("Initial commit")
                    .setAuthor("Test", "test@example.com")
                    .call();

            writeJavaFile(javaFile, secondVersion());
            git.add().addFilepattern(".").call();
            RevCommit secondCommit = git.commit()
                    .setMessage("Update method body")
                    .setAuthor("Test", "test@example.com")
                    .call();

            DiffRequest request = DiffRequest.builder()
                    .repoPath(repoDir.toString())
                    .oldRevision(firstCommit.getName())
                    .newRevision(secondCommit.getName())
                    .javaVersion(8)
                    .build();

            MvcResult result = mockMvc.perform(post("/api/diff/analyze/csv")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", containsString("text/csv")))
                    .andExpect(header().string("Content-Disposition", containsString("attachment; filename=\"diff-report-")))
                    .andReturn();

            String csv = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
            org.junit.jupiter.api.Assertions.assertTrue(csv.startsWith("Flag,Review Category,File,Importance"));
            org.junit.jupiter.api.Assertions.assertTrue(csv.contains("src/main/java/com/example/SampleService.java"));
            org.junit.jupiter.api.Assertions.assertTrue(csv.contains("METHOD_BODY_CHANGED"));
            org.junit.jupiter.api.Assertions.assertTrue(csv.contains("old: 5-7 | new: 5-10"));
            org.junit.jupiter.api.Assertions.assertTrue(csv.contains(",YES,1,"));
        }
    }

    private void writeJavaFile(Path javaFile, String content) throws IOException {
        Files.createDirectories(javaFile.getParent());
        Files.writeString(javaFile, content, StandardCharsets.UTF_8);
    }

    private String firstVersion() {
        return """
                package com.example;

                public class SampleService {

                    public String greet(String name) {
                        return "Hello " + name;
                    }
                }
                """;
    }

    private String secondVersion() {
        return """
                package com.example;

                public class SampleService {

                    public String greet(String name) {
                        if (name == null) {
                            throw new IllegalArgumentException("name cannot be null");
                        }
                        return "Hello " + name.trim();
                    }
                }
                """;
    }

    private String oldControllerVersion() {
        return """
                package com.example.old;

                public class AuthController {

                    public String login() {
                        return "ok";
                    }
                }
                """;
    }

    private String newControllerVersion() {
        return """
                package com.example.shared;

                public class AuthController {

                    public String login() {
                        return "ok";
                    }
                }
                """;
    }

    private String generatedVersion() {
        return """
                package com.example;

                public class QAuthController {
                }
                """;
    }

    private String renameBeforeVersion() {
        return """
                package com.example;

                public class LegacyService {

                    public String greet(String name) {
                        return "Hello " + name;
                    }
                }
                """;
    }

    private String renameAfterVersion() {
        return """
                package com.example;

                public class ModernService {

                    public String welcome(String name) {
                        return "Hello " + name;
                    }
                }
                """;
    }

    private String annotationBeforeVersion() {
        return """
                package com.example;

                public class PaymentService {

                    public String process(String orderId) {
                        return orderId;
                    }
                }
                """;
    }

    private String annotationAfterVersion() {
        return """
                package com.example;

                import org.springframework.security.access.prepost.PreAuthorize;
                import org.springframework.transaction.annotation.Transactional;

                public class PaymentService {

                    @Transactional
                    @PreAuthorize("hasRole('ADMIN')")
                    public String process(String orderId) {
                        return orderId;
                    }
                }
                """;
    }

    private String multiModuleBeforeVersion() {
        return """
                package com.example.service;

                public class OrderService {

                    public String load(String orderId) {
                        return orderId;
                    }
                }
                """;
    }

    private String multiModuleAfterVersion() {
        return """
                package com.example.service;

                public class OrderManager {

                    public String fetch(String orderId) {
                        return orderId;
                    }
                }
                """;
    }

    private String multiModuleAfterVersionWithBehaviorChange() {
        return """
                package com.example.service;

                public class OrderManager {

                    public String fetch(String orderId) {
                        if (orderId == null) {
                            throw new IllegalArgumentException("orderId cannot be null");
                        }
                        return orderId.trim();
                    }
                }
                """;
    }

    private String sameClassBeforeVersion() {
        return """
                package gov.xxx.util;

                public class A {

                    public String value() {
                        return "ok";
                    }
                }
                """;
    }

    private String sameClassAfterVersion() {
        return """
                package gov.yyy.kubik.core.model;

                public class A {

                    public String value() {
                        return "ok";
                    }
                }
                """;
    }
}
