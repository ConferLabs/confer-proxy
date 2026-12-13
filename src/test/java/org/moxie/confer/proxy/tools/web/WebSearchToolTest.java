package org.moxie.confer.proxy.tools.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.moxie.confer.proxy.documents.DocumentToolSession;
import org.moxie.confer.proxy.services.TavilySearchService;
import org.moxie.confer.proxy.tools.ToolExecutionContext;
import org.moxie.confer.proxy.tools.ToolResult;
import org.moxie.confer.proxy.workers.WorkerWorkspace;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WebSearchToolTest {

  @Mock
  private TavilySearchService tavilySearch;

  @Mock
  private DocumentToolSession documentSession;

  @Mock
  private WorkerWorkspace workerWorkspace;

  @Test
  void searchesForTheQuery() {
    WebSearchTool tool = new WebSearchTool(tavilySearch, new ObjectMapper());
    when(tavilySearch.search("confidential computing")).thenReturn(
        new TavilySearchService.SearchResponse("confidential computing", List.of()));

    ToolResult result = tool.execute(
        "{\"query\":\"confidential computing\"}",
        new ToolExecutionContext(documentSession, workerWorkspace));

    assertTrue(result.modelContent().contains("confidential computing"));
  }

  @Test
  void returnsAnErrorToTheModelWhenTheQueryIsMissing() {
    WebSearchTool tool = new WebSearchTool(tavilySearch, new ObjectMapper());

    ToolResult missing = tool.execute("{}", new ToolExecutionContext(documentSession, workerWorkspace));
    ToolResult blank   = tool.execute("{\"query\":\" \"}", new ToolExecutionContext(documentSession, workerWorkspace));

    assertTrue(missing.modelContent().startsWith("Error executing web search"));
    assertTrue(blank.modelContent().startsWith("Error executing web search"));
    verify(tavilySearch, never()).search(anyString());
  }
}
