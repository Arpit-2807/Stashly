package com.arpit.stashly;

import java.io.IOException;

public class StashlyMain {

    public static void main(String[] args) throws IOException {
        int port = 6380;
        Store store = new Store();
        ExpiryCleaner cleaner = new ExpiryCleaner(store,100); // runs every 100 ms
        cleaner.start();

        StashlyServer server = new StashlyServer(port, new CommandHandler(store));
        server.start();
        System.out.println("Stashly is listening on port " + port);
        server.run();
    }
}
