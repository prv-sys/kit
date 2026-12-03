(ns kit.metrics-middleware-test
  "An app generated without +metrics gets working metrics once kit-metrics and a
   :metrics/prometheus registry are added later (what the :kit/metrics module
   does), and still works without them."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [babashka.fs :as fs]
            [babashka.process :as p]))

(def ^:private kit-metrics-version
  (get (edn/read-string (slurp "libs/deps-template/resources/io/github/kit_clj/kit/versions.edn"))
       "kit-metrics"))

(def ^:private app-dir
  (delay
    (let [dir (doto (fs/create-temp-dir {:prefix "metrics-app"}) (fs/delete-on-exit))]
      (p/check (p/sh ["clojure"
                      "-Sdeps" "{:deps {io.github.kit-clj/kit {:local/root \".\"}}}"
                      "-T:deps-new"
                      ":template" "io.github.kit-clj/kit"
                      ":target-dir" (pr-str (str dir))
                      ":name" "yourname/app"
                      ":overwrite" "delete"]))
      (str dir))))

(def ^:private probe
  "Runs in the generated app: wraps a stub handler (200 for /, 404 for
   anything else) with the app's wrap-base, sends GET / then GET /metrics,
   and prints what came back."
  "(require '[yourname.app.web.middleware.core :as mw] '[integrant.core :as ig])
   (let [metrics? (some? (clojure.java.io/resource \"kit/edge/utils/metrics.clj\"))
         registry (when metrics?
                    (require 'kit.edge.utils.metrics)
                    (ig/init-key :metrics/prometheus {}))
         handler  ((mw/wrap-base (cond-> {:site-defaults-config {}
                                          :cookie-secret        \"0123456789abcdef\"}
                                   registry (assoc :metrics registry)))
                   (fn [{:keys [uri]}]
                     (if (= uri \"/\")
                       {:status 200 :headers {} :body \"ok\"}
                       {:status 404 :headers {} :body \"not found\"})))
         get      (fn [uri] (handler {:request-method :get :uri uri :headers {}}))
         root     (get \"/\")
         metrics  (get \"/metrics\")]
     (prn {:iapetos?       (some? (clojure.java.io/resource \"iapetos/core.clj\"))
           :root-status    (:status root)
           :metrics-status (:status metrics)
           :metrics-body   (str (:body metrics))}))
   (shutdown-agents)")

(defn- run-probe [extra-deps]
  (let [{:keys [out]} (p/check (p/sh (cond-> ["clojure"]
                                       extra-deps (into ["-Sdeps" (pr-str {:deps extra-deps})])
                                       true       (into ["-M:dev" "-e" probe]))
                                     {:dir @app-dir}))]
    (edn/read-string (last (str/split-lines out)))))

(deftest metrics-added-after-generation-are-served
  (let [{:keys [iapetos? root-status metrics-status metrics-body]}
        (run-probe {'io.github.kit-clj/kit-metrics {:mvn/version kit-metrics-version}})]
    (is iapetos?)
    (is (= 200 root-status))
    (testing "wrap-base exposes the registry and counts requests"
      (is (= 200 metrics-status))
      (is (str/includes? metrics-body "http_requests_total{method=\"GET\",status=\"200\",statusClass=\"2XX\",path=\"/\"")))))

(deftest middleware-works-without-kit-metrics
  (let [{:keys [iapetos? root-status metrics-status]} (run-probe nil)]
    (is (not iapetos?) "iapetos is not on the classpath")
    (is (= 200 root-status))
    (is (= 404 metrics-status) "/metrics is left to the app's own routes")))
