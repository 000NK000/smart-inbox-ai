package com.smartinbox.processor.stocks;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StockBoardTest {
    final ObjectMapper json = new ObjectMapper();

    @Test void pricesRequireMatchingUsEquity() throws Exception {
        var equity = YahooBoardQuotes.EQUITIES.get(2);
        var data = json.readTree("""
            {"meta":{"currency":"USD","instrumentType":"EQUITY","symbol":"AAPL","longName":"Apple Inc.",
            "exchangeName":"NMS","regularMarketTime":1790000000,"regularMarketPrice":10.25,"previousClose":9.5,
            "chartPreviousClose":9.25},"indicators":{"quote":[{"close":[10,null,0,10.25]}]}}
            """);
        var quote = YahooBoardQuotes.parse(equity,data);
        assertEquals("10.25",quote.price().toPlainString());
        assertEquals("9.5",quote.previous().toPlainString());
        assertEquals(2,quote.trend().size());
        for (var field : List.of("currency","instrumentType","symbol","longName","exchangeName","regularMarketTime","regularMarketPrice")) {
            var copy = data.deepCopy();
            ((com.fasterxml.jackson.databind.node.ObjectNode) copy.path("meta")).remove(field);
            assertThrows(IllegalArgumentException.class, () -> YahooBoardQuotes.parse(equity,copy));
        }
    }

    @Test void independentPositionsSurviveRestartAndRejectLostUpdates(@TempDir Path folder) {
        var yahoo = mock(YahooBoardQuotes.class);
        when(yahoo.snapshot()).thenReturn(Map.of());
        var board = new StockBoardController(new StockSecretStore(folder.toString(),json),yahoo,json);
        assertEquals(3,board.board().size());
        assertEquals(3,board.board().stream().map(StockBoardController.Row::symbol).distinct().count());
        for (var invalid : List.of(new StockBoardController.Edit("BAD","2","33",0L),
                new StockBoardController.Edit("AMZN","2","0",0L),new StockBoardController.Edit("AMZN","-1","3",0L)))
            assertEquals(400,board.update(invalid).getStatusCode().value());
        var edit = new StockBoardController.Edit("AMZN","0.12345678","99.59",0L);
        assertEquals(200,board.update(edit).getStatusCode().value());
        assertEquals(409,board.update(edit).getStatusCode().value());
        var again = new StockBoardController(new StockSecretStore(folder.toString(),json),yahoo,json);
        assertEquals(new StockBoardController.Position("0.12345678","99.59",1L),again.board().get(0).position());
        assertNull(again.board().get(0).quote());
        assertEquals("",again.board().get(1).position().shares());
        assertEquals(200,again.update(new StockBoardController.Edit("AMZN","0","",1L)).getStatusCode().value());
        assertEquals("",again.board().get(0).position().shares());
        assertEquals(409,again.update(edit).getStatusCode().value());
    }
}
