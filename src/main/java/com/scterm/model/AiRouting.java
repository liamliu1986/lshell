package com.scterm.model;

public class AiRouting {

    private Route chat = new Route();
    private Route completion = new Route();
    private String globalPrompt;

    public Route getChat() {
        return chat;
    }

    public void setChat(Route chat) {
        this.chat = chat == null ? new Route() : chat;
    }

    public Route getCompletion() {
        return completion;
    }

    public void setCompletion(Route completion) {
        this.completion = completion == null ? new Route() : completion;
    }

    public String getGlobalPrompt() {
        return globalPrompt;
    }

    public void setGlobalPrompt(String globalPrompt) {
        this.globalPrompt = globalPrompt;
    }

    public static class Route {
        private String providerId;
        private String model;

        public String getProviderId() {
            return providerId;
        }

        public void setProviderId(String providerId) {
            this.providerId = providerId;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public boolean isConfigured() {
            return providerId != null && !providerId.isBlank() && model != null && !model.isBlank();
        }
    }
}
