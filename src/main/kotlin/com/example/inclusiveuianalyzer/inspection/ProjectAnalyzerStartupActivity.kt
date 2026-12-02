package com.example.inclusiveuianalyzer.inspection

import com.example.inclusiveuianalyzer.report.AnalysisReportService
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity

class ProjectAnalyzerStartupActivity : ProjectActivity, DumbAware {

    private val logger = Logger.getInstance(ProjectAnalyzerStartupActivity::class.java)

    override suspend fun execute(project: Project) {
        DumbService.getInstance(project).runWhenSmart {
            logger.info(">>> Project-wide analysis STARTED for project '${project.name}' <<<")
            logger.info("Accessibility Report tool window should appear inside the IDE where this plugin is running")
            project.getService(AnalysisReportService::class.java).refreshReport()
            logger.info(">>> Project-wide analysis refresh requested <<<")
        }
    }
}
